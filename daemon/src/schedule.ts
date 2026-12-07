// Scheduled prompts (schedule.*): a prompt sent to a session later, as the user would send it, at
// a time or when the turn that runs now ends. The daemon keeps them in its database, so they
// survive a restart; one whose time passed while the daemon was down is sent when it starts.
import type { ScheduledPrompt } from "@neoworks-dev/neo-protocol/types";
import type { Logger } from "./log.ts";
import { BadRequestError } from "./sessions.ts";
import type { SessionStore } from "./store.ts";

export interface ScheduleParts {
  store: SessionStore;
  /** Sends the prompt to its session as if `app` had sent it. */
  send(prompt: ScheduledPrompt): void;
  /** Whether a turn runs in the session. */
  running(session: string): boolean;
  /** Whether the session is there. */
  exists(session: string): boolean;
  /** The session's scheduled prompts changed (its info shows them). */
  changed(session: string): void;
  log: Logger;
  /** Unix ms; Date.now unless a test sets the time. */
  now?: () => number;
  /** How a timer is set; setTimeout unless a test drives time itself. */
  setTimer?: (fn: () => void, ms: number) => unknown;
  clearTimer?: (timer: unknown) => void;
}

/** setTimeout can't wait longer than this (about 24.8 days); a later time is waited for in steps. */
const MAX_WAIT_MS = 2 ** 31 - 1;

export class PromptScheduler {
  private readonly prompts = new Map<string, ScheduledPrompt>();
  private timer: unknown;
  private stopListening: (() => void) | undefined;
  private closed = false;

  constructor(private readonly parts: ScheduleParts) {
    for (const prompt of parts.store.loadScheduled()) this.prompts.set(prompt.id, prompt);
  }

  private now(): number {
    return (this.parts.now ?? Date.now)();
  }

  /**
   * Starts sending: what is due goes now, and each turn that ends sends the prompts that waited
   * for it. A prompt that waits for a turn's end whose session runs none (the daemon restarted
   * meanwhile, the turn ended) is sent now: there is nothing left to wait for.
   */
  start(): void {
    this.stopListening = this.parts.store.onAppend(({ session, event }) => {
      if (event.type !== "turn_ended") return;
      // After the turn is over for the session, not inside the append that ends it.
      this.later(() => this.afterTurn(session));
    });
    for (const prompt of [...this.prompts.values()]) {
      if (prompt.afterTurn === true && !this.parts.running(prompt.session)) this.fire(prompt);
    }
    this.tick();
  }

  /** Keeps a prompt to send, and sends it at once if it is already due. */
  add(params: {
    session: string;
    app: string;
    text: string;
    at?: number;
    afterTurn?: boolean;
  }): ScheduledPrompt {
    const { session, app, text, at, afterTurn } = params;
    if (!this.parts.exists(session)) throw new BadRequestError(`no session ${session}`);
    if (text.trim() === "") throw new BadRequestError("nothing to send");
    if ((at === undefined) === (afterTurn !== true)) {
      throw new BadRequestError("give a time (at) or afterTurn, one of the two");
    }
    const prompt: ScheduledPrompt = {
      id: crypto.randomUUID(),
      session,
      app,
      text,
      createdAt: this.now(),
    };
    if (at !== undefined) prompt.at = at;
    else prompt.afterTurn = true;
    this.prompts.set(prompt.id, prompt);
    this.parts.store.saveScheduled(prompt);
    // Nothing runs: nothing to wait for.
    if (prompt.afterTurn === true && !this.parts.running(session)) this.fire(prompt);
    else this.tick();
    this.parts.changed(session);
    return prompt;
  }

  /** What waits, the next to be sent first: the prompts for a time by it, those for a turn's end after. */
  list(session?: string): ScheduledPrompt[] {
    return [...this.prompts.values()]
      .filter((prompt) => session === undefined || prompt.session === session)
      .sort(
        (a, b) =>
          (a.at ?? Number.MAX_SAFE_INTEGER) - (b.at ?? Number.MAX_SAFE_INTEGER) ||
          a.createdAt - b.createdAt,
      );
  }

  /** Drops a prompt before it is sent. Whether it was waiting. */
  cancel(id: string): boolean {
    const prompt = this.prompts.get(id);
    if (!prompt) return false;
    this.drop(prompt);
    this.tick();
    return true;
  }

  /** The session is gone: what waited for it is dropped. */
  forget(session: string): void {
    for (const prompt of this.list(session)) {
      this.prompts.delete(prompt.id);
      this.parts.store.deleteScheduled(prompt.id);
    }
    this.tick();
  }

  /** Sends what is due, and waits for what comes next. Driven by the timer; tests call it. */
  tick(): void {
    if (this.closed) return;
    this.clear();
    const now = this.now();
    for (const prompt of this.list()) {
      if (prompt.at !== undefined && prompt.at <= now) this.fire(prompt);
    }
    const next = this.list().find((prompt) => prompt.at !== undefined);
    if (next?.at === undefined) return;
    const wait = Math.min(Math.max(next.at - this.now(), 0), MAX_WAIT_MS);
    this.timer = (this.parts.setTimer ?? defaultTimer)(() => this.tick(), wait);
  }

  close(): void {
    this.closed = true;
    this.stopListening?.();
    this.clear();
  }

  private afterTurn(session: string): void {
    if (this.closed) return;
    for (const prompt of this.list(session)) {
      if (prompt.afterTurn === true) this.fire(prompt);
    }
  }

  /**
   * Sends it. It is dropped first: if the daemon dies in between, the prompt is lost, never sent
   * twice, and the user can see in the chat what was sent.
   */
  private fire(prompt: ScheduledPrompt): void {
    this.drop(prompt);
    try {
      this.parts.send(prompt);
    } catch (err) {
      this.parts.log.error(`scheduled prompt for ${prompt.session} not sent: ${String(err)}`);
    }
  }

  private drop(prompt: ScheduledPrompt): void {
    this.prompts.delete(prompt.id);
    this.parts.store.deleteScheduled(prompt.id);
    this.parts.changed(prompt.session);
  }

  private later(work: () => void): void {
    setTimeout(work, 0);
  }

  private clear(): void {
    if (this.timer === undefined) return;
    (this.parts.clearTimer ?? defaultClear)(this.timer);
    this.timer = undefined;
  }
}

function defaultTimer(fn: () => void, ms: number): unknown {
  const timer = setTimeout(fn, ms);
  timer.unref();
  return timer;
}

function defaultClear(timer: unknown): void {
  clearTimeout(timer as ReturnType<typeof setTimeout>);
}
