// Bus hub: protocol handling for one daemon, independent of the transport (server.ts adapts it to
// WebSocket-over-Unix-socket; tests drive it directly).
import { findAgent } from "@neoworks-dev/neo-protocol/agent";
import type {
  AgentDefinitionInfo,
  Envelope,
  ErrorCode,
  FileChanged,
  HarnessInfo,
  HarnessSettings,
  SessionEventRecord,
  SlashCommand,
  SpeechAudio,
  SpendResult,
  Theme,
  UiAction,
  UserSettings,
  ViewPage,
} from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import { readFile } from "node:fs/promises";
import { isAbsolute, join } from "node:path";
import type { AppAsks } from "./app-ask.ts";
import type { AppMessages } from "./app-message.ts";
import type { AssetStore } from "./assets.ts";
import type { GithubRun } from "./github.ts";
import type { Logger } from "./log.ts";
import { NotFoundError, type SessionManager } from "./sessions.ts";
import type { SessionStore } from "./store.ts";
import type { Terminals } from "./terminals.ts";
import type { LiveRelay } from "./live.ts";
import type { SearchIndex } from "./search.ts";
import type { PromptScheduler } from "./schedule.ts";
import type { ConnectorRegistry } from "./gateway/registry.ts";
import { parseViewKey, type ViewManager, viewKey } from "./view/views.ts";
import { BadRequestError, type FocusManager } from "./focus.ts";
import { contextOf } from "./context.ts";
import { changeOf, changesOf } from "./changes.ts";
import { ProjectIcons } from "./project-icon.ts";

export const PROTOCOL_VERSION = 1;

/** The longest text an app may put into a session's input (app.draft). */
const MAX_DRAFT = 20_000;

export interface Transport {
  send(frame: string): void;
}

export interface ClientHandle {
  receive(frame: string): void;
  closed(): void;
}

export interface HubParts {
  connectors?: ConnectorRegistry;
  focus?: FocusManager;
  views?: ViewManager;
  theme?: Theme;
  /** The /settings toggles: sent after welcome and to every client when one flips. */
  userSettings?: {
    get: () => UserSettings;
    onChange: (listener: (settings: UserSettings) => void) => void;
  };
  assets?: AssetStore;
  /** Writes out what the user said (speech.transcribe); rejects with BadRequestError. */
  transcribe?: (audio: SpeechAudio) => Promise<string>;
  /** Runs a GitHub command for a client (github.call); rejects with BadRequestError. */
  github?: GithubRun;
  /** Runs a ui.action; rejects with NotFoundError/BadRequestError for impossible ones. */
  action?: (action: UiAction, from: string) => Promise<void>;
  /**
   * A command typed as input (/model…): its work, or undefined when the text isn't one. The
   * context is bound to the client that typed it.
   */
  command?: (session: string, text: string, context: CommandContext) => Promise<void> | undefined;
  /**
   * Input that is not a command, before it is queued: the text the agent gets in its place (a
   * plugin's /command expanded) and what the chat shows (what was typed), or undefined to leave
   * it. Also the moment to bring the session up to date on what it can do.
   */
  expand?: (session: string, text: string) => { text: string; shown: string } | undefined;
  /** The harnesses a session can switch to with their options (session.settings). */
  settings?: (session: string, known?: boolean) => Promise<HarnessSettings[]>;
  /** The session's / menu (session.commands). */
  menu?: (session: string) => SlashCommand[];
  /** The agents a session can run on, for the user to pick from (harnesses.list). */
  harnesses?: () => HarnessInfo[];
  /** The agent definitions a session in `cwd` (default: the daemon's) can run as (agents.list). */
  agents?: (cwd?: string) => AgentDefinitionInfo[];
  /** Makes the session run as the definition, as /agent <name> does (session.create {agent}). */
  runAs?: (session: string, agent: string) => Promise<void>;
  /** Shells clients open and drive (terminal.*). */
  terminals?: Terminals;
  /** Whether clients on the remote listener may use them too (config.json remote.terminals). */
  remoteTerminals?: boolean;
  /** What apps show while the agent drives them, for the user (live.*). */
  live?: LiveRelay<Client>;
  /** The questions apps ask the user (app.ask). */
  appAsks?: AppAsks<Client>;
  /** What apps tell the session's agent (app.message). */
  appMessages?: AppMessages;
  /**
   * Runs an open app's tool for a client, in no session (app.call); rejects with NotFoundError
   * when the app isn't open or hasn't the tool.
   */
  callApp?: (
    app: string,
    tool: string,
    args: Record<string, unknown>,
  ) => Promise<{ error: boolean; text: string; structured?: unknown }>;
  /** Every session's conversation, searchable (session.search). */
  search?: SearchIndex;
  /** What the agents cost over the last `days` days (spend.get). */
  spend?: (days: number, utcOffset: number) => SpendResult;
  /** The prompts waiting to be sent to sessions (schedule.*). */
  schedule?: PromptScheduler;
}

/** What a command can do with the client that ran it. */
export interface CommandContext {
  /**
   * Asks that client for a secret (an API key, a login code). The question and the answer travel
   * over the bus to it alone and are never stored or logged. undefined: cancelled, the client
   * went away, or the signal aborted.
   */
  askSecret(title: string, placeholder?: string, signal?: AbortSignal): Promise<string | undefined>;
}

export interface DaemonInfo {
  version: string;
  pid: number;
  startedAt: number;
}

/** One connected client. Opaque outside the hub: handed to askSecret by whoever got it from a command. */
export interface Client {
  transport: Transport;
  name?: string;
  subscriptions: Set<string>;
  views: Set<string>;
  /** Came in on the remote listener (another device). */
  remote: boolean;
  /** The terminals it is attached to. */
  terminals: Set<string>;
}

interface PendingSecret {
  client: Client;
  /** undefined: cancelled. */
  resolve: (value: string | undefined) => void;
}

/** A tool call sent to the app that runs the tool itself, and waiting for its answer. */
interface PendingToolCall {
  client: Client;
  settle: (result: CallToolResult | Error) => void;
}

/** How long an app has to answer a tool call; the same as an MCP tool's. */
const TOOL_CALL_MS = 5 * 60_000;

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Best-effort id of an invalid frame, so the error can still be correlated. */
function frameId(parsed: unknown): string | undefined {
  if (typeof parsed !== "object" || parsed === null || !("id" in parsed)) return undefined;
  return typeof parsed.id === "string" ? parsed.id : undefined;
}

/** The sessions a client follows: those it subscribed to, and those it has a view of. */
function followedBy(client: Client): Set<string> {
  const sessions = new Set(client.subscriptions);
  for (const key of client.views) sessions.add(parseViewKey(key).session);
  return sessions;
}

/** How often a session's overview may update while it streams. */
const SESSION_CHANGE_MS = 250;

/** A request that holds the daemon up longer than this is logged on its own. */
const SLOW_REQUEST_MS = 100;

/** Every LOAD_WINDOW_MS the requests that took the most are logged, when they took LOAD_MS. */
const LOAD_WINDOW_MS = 60_000;
const LOAD_MS = 1000;

export class Hub {
  private readonly clients = new Set<Client>();
  private readonly projectIcons = new ProjectIcons();
  private readonly pendingChanges = new Map<string, ReturnType<typeof setTimeout>>();
  /** How many requests of each topic (and client) came in this window, and the time they took. */
  private readonly load = new Map<string, { count: number; ms: number }>();
  private readonly loadTimer = setInterval(() => this.reportLoad(), LOAD_WINDOW_MS);
  /** Open secret questions by id. Kept only here: never in the store, never in a log. */
  private readonly secrets = new Map<string, PendingSecret>();
  private secretCount = 0;
  /** Tool calls sent to apps that run their tools themselves, by id. */
  private readonly toolCalls = new Map<string, PendingToolCall>();
  private toolCallCount = 0;

  constructor(
    private readonly store: SessionStore,
    private readonly sessions: SessionManager,
    private readonly info: DaemonInfo,
    private readonly log: Logger,
    private readonly parts: HubParts = {},
  ) {
    this.loadTimer.unref();
    const { connectors, focus, views } = parts;
    // An app with no MCP server of its own (a phone) runs its tools on its bus connection.
    connectors?.carryCalls((owner, app, tool, args, signal) =>
      this.callClient(owner as Client, app, tool, args, signal),
    );
    if (views) {
      views.watched = (session, agent) => {
        const key = viewKey(session, agent);
        for (const client of this.clients) if (client.views.has(key)) return true;
        return false;
      };
    }
    views?.onPatch((payload) => {
      const key = viewKey(payload.session, payload.agent);
      for (const client of this.clients) {
        if (client.views.has(key)) this.send(client, { topic: "view.patch", payload });
      }
    });
    focus?.onChange((payload) => this.broadcastAll({ topic: "agent.focus", payload }));
    parts.userSettings?.onChange((payload) => {
      this.broadcastAll({ topic: "user.settings", payload });
    });
    focus?.onLeave((session) => this.releaseIfUnused(session));
    sessions.onRemove((id) => this.sessionRemoved(id));
    // Coalesce bursts (an app registering, then listing its tools) into one broadcast.
    let scheduled = false;
    connectors?.onChange(() => {
      if (scheduled) return;
      scheduled = true;
      queueMicrotask(() => {
        scheduled = false;
        this.broadcastAll({
          topic: "connectors.changed",
          payload: { connectors: connectors.list() },
        });
      });
    });
    // Appends are synchronous and so is subscribe's replay, so a subscriber either got an event
    // in its replay or gets it here — never both, never neither.
    store.onAppend((record) => {
      this.broadcast(record);
      // A turn that ends while somebody has the session open is seen.
      if (record.event.type === "turn_ended" && this.viewed(record.session)) {
        store.markSeen(record.session);
      }
      this.sessionChanged(record.session);
    });
    sessions.onStateChange((id) => this.sessionChanged(id));
    parts.terminals?.onOutput((terminal, bytes) => {
      const data = Buffer.from(bytes).toString("base64");
      for (const client of this.clients) {
        if (client.terminals.has(terminal)) {
          this.send(client, { topic: "terminal.output", payload: { terminal, data } });
        }
      }
    });
    parts.terminals?.onExit((terminal, code) => {
      const payload: Extract<Envelope, { topic: "terminal.exited" }>["payload"] = { terminal };
      if (code !== undefined) payload.code = code;
      for (const client of this.clients) {
        if (client.terminals.delete(terminal)) {
          this.send(client, { topic: "terminal.exited", payload });
        }
      }
    });
  }

  connect(transport: Transport, options: { remote?: boolean } = {}): ClientHandle {
    const client: Client = {
      transport,
      subscriptions: new Set(),
      views: new Set(),
      remote: options.remote === true,
      terminals: new Set(),
    };
    this.clients.add(client);
    return {
      receive: (frame) => this.receive(client, frame),
      closed: () => {
        this.clients.delete(client);
        for (const [id, pending] of this.secrets) {
          if (pending.client !== client) continue;
          this.secrets.delete(id);
          pending.resolve(undefined);
        }
        for (const pending of [...this.toolCalls.values()]) {
          if (pending.client === client) pending.settle(new Error("the app disconnected"));
        }
        void this.parts.connectors?.disconnect(client);
        // Its questions are withdrawn: the cards close, nobody is left to answer them.
        this.parts.appAsks?.disconnect(client);
        for (const end of this.parts.live?.disconnect(client) ?? []) {
          this.toFollowers(end.session, { topic: "live.end", payload: end });
        }
        for (const session of followedBy(client)) this.releaseIfUnused(session);
      },
    };
  }

  get clientCount(): number {
    return this.clients.size;
  }

  /**
   * Asks one client for a secret and waits. Sent as secret.request to that client only; nothing
   * about it reaches the session log or any other client. Resolves with the value, or undefined
   * when the client answers without one, disconnects, or the signal aborts first (the client is
   * not told: its field closes with the session or the next question).
   */
  askSecret(
    client: Client,
    question: { session: string; title: string; placeholder?: string },
    signal?: AbortSignal,
  ): Promise<string | undefined> {
    if (!this.clients.has(client) || signal?.aborted === true) return Promise.resolve(undefined);
    this.secretCount += 1;
    const id = `s${this.secretCount}`;
    return new Promise((resolve) => {
      const done = (value: string | undefined): void => {
        signal?.removeEventListener("abort", onAbort);
        resolve(value);
      };
      const onAbort = (): void => {
        this.secrets.delete(id);
        done(undefined);
      };
      this.secrets.set(id, { client, resolve: done });
      signal?.addEventListener("abort", onAbort, { once: true });
      const payload: Extract<Envelope, { topic: "secret.request" }>["payload"] = {
        id,
        session: question.session,
        title: question.title,
      };
      if (question.placeholder !== undefined) payload.placeholder = question.placeholder;
      this.send(client, { topic: "secret.request", payload });
    });
  }

  /**
   * Runs `app`'s tool on the client that registered it: sent as app.tool_call, answered with
   * app.tool_result. Rejects when the client goes away, doesn't answer in time or the signal
   * aborts first.
   */
  private callClient(
    client: Client,
    app: string,
    tool: string,
    args: Record<string, unknown>,
    signal?: AbortSignal,
  ): Promise<CallToolResult> {
    if (!this.clients.has(client)) return Promise.reject(new Error("the app disconnected"));
    if (signal?.aborted === true) return Promise.reject(new Error("cancelled"));
    this.toolCallCount += 1;
    const id = `t${this.toolCallCount}`;
    return new Promise((resolve, reject) => {
      const onAbort = (): void => settle(new Error("cancelled"));
      const timer = setTimeout(
        () => settle(new Error(`the app didn't answer in ${TOOL_CALL_MS / 60_000} minutes`)),
        TOOL_CALL_MS,
      );
      const settle = (result: CallToolResult | Error): void => {
        clearTimeout(timer);
        signal?.removeEventListener("abort", onAbort);
        this.toolCalls.delete(id);
        if (result instanceof Error) reject(result);
        else resolve(result);
      };
      this.toolCalls.set(id, { client, settle });
      signal?.addEventListener("abort", onAbort, { once: true });
      this.send(client, { topic: "app.tool_call", id, payload: { app, tool, args } });
    });
  }

  /**
   * Deletes the session if it is empty (see SessionManager.removable) and nothing follows it
   * any more: no client's subscription or view, and not the agent's current session.
   */
  private releaseIfUnused(session: string): void {
    if (this.isFollowed(session)) {
      return;
    }
    if (this.parts.focus?.current().session === session) {
      return;
    }
    if (!this.sessions.removable(session)) {
      return;
    }
    this.sessions.remove(session);
  }

  /** Whether some client has the session's own view open: somebody is looking at it. */
  private viewed(session: string): boolean {
    const key = viewKey(session);
    for (const client of this.clients) {
      if (client.views.has(key)) return true;
    }
    return false;
  }

  /** Whether some client has the session subscribed, or one of its views. */
  private isFollowed(session: string): boolean {
    for (const client of this.clients) {
      if (followedBy(client).has(session)) {
        return true;
      }
    }
    return false;
  }

  /** Sends to every client following `session` (subscribed, or with one of its views open). */
  private toFollowers(session: string | undefined, envelope: Envelope): void {
    if (session === undefined) return;
    for (const client of this.clients) {
      if (followedBy(client).has(session)) this.send(client, envelope);
    }
  }

  /** Tells every client a session is gone; a session.changed still pending for it is dropped. */
  private sessionRemoved(id: string): void {
    const pending = this.pendingChanges.get(id);
    if (pending !== undefined) {
      clearTimeout(pending);
      this.pendingChanges.delete(id);
    }
    this.broadcastAll({ topic: "session.removed", payload: { id } });
  }

  private broadcast(record: SessionEventRecord): void {
    for (const client of this.clients) {
      if (client.subscriptions.has(record.session)) {
        this.send(client, { topic: "session.events", payload: record });
      }
    }
  }

  /**
   * session.changed for overviews: at most one per session per SESSION_CHANGE_MS (a streaming
   * turn appends many events), and always one after the last change.
   */
  private sessionChanged(id: string): void {
    if (this.pendingChanges.has(id)) return;
    const timer = setTimeout(() => {
      this.pendingChanges.delete(id);
      try {
        const payload = this.sessions.info(id);
        if (payload) this.broadcastAll({ topic: "session.changed", payload });
      } catch (err) {
        // The store closed in between (shutdown, tests that skip close()).
        this.log.warn(`session.changed for ${id}: ${String(err)}`);
      }
    }, SESSION_CHANGE_MS);
    this.pendingChanges.set(id, timer);
  }

  /** Drops pending broadcasts; call before closing the store. */
  close(): void {
    for (const timer of this.pendingChanges.values()) clearTimeout(timer);
    this.pendingChanges.clear();
    clearInterval(this.loadTimer);
  }

  /** Logs the requests that took the most time in the window, if they took long together. */
  private reportLoad(): void {
    const entries = [...this.load.entries()].sort((a, b) => b[1].ms - a[1].ms);
    this.load.clear();
    const total = entries.reduce((sum, [, { ms }]) => sum + ms, 0);
    if (total < LOAD_MS) return;
    const top = entries
      .slice(0, 5)
      .map(([key, { count, ms }]) => `${key} ×${count} ${Math.round(ms)}ms`)
      .join(", ");
    this.log.warn(`bus requests took ${Math.round(total)}ms in the last minute: ${top}`);
  }

  /** Tells every client (except the one it came from) that a file changed. */
  fileChanged(payload: FileChanged, except?: Client): void {
    for (const client of this.clients) {
      if (client !== except && client.name !== undefined) {
        this.send(client, { topic: "file.changed", payload });
      }
    }
  }

  private broadcastAll(envelope: Envelope): void {
    for (const client of this.clients) if (client.name !== undefined) this.send(client, envelope);
  }

  /**
   * The app a client's action runs as: the one it registered (terminal-2, …), like its typed
   * input, so a press that queues a message is that app's to take back. Its bus name is the same
   * for every terminal; it is only the fallback.
   */
  private actingApp(client: Client): string {
    const registered = this.parts.connectors?.appsOf(client)[0];
    if (registered !== undefined) return registered;
    return client.name ?? "ui";
  }

  /**
   * The app a request speaks for: the one it names, or the connection's first. A client speaks
   * for the apps it registered, no others; one that registered none is by its client name.
   */
  /**
   * An app's text for a session (app.draft, app.note): the app it speaks for, the session
   * (default: the agent's current one) and the text, not empty and not over MAX_DRAFT.
   */
  private appText(
    client: Client,
    payload: { app?: string; session?: string; text: string },
    what: string,
  ): { app: string; session: string; text: string } {
    const app = this.speakingApp(client, payload.app);
    const { text } = payload;
    if (text.trim() === "") throw new BadRequestError(`the ${what} is empty`);
    if (text.length > MAX_DRAFT) {
      throw new BadRequestError(`the ${what} is over ${MAX_DRAFT} characters`);
    }
    const session = payload.session ?? this.parts.focus?.current().session;
    if (session === undefined) throw new BadRequestError("the agent has no session");
    if (this.sessions.info(session) === undefined) throw new NotFoundError(`no session ${session}`);
    return { app, session, text };
  }

  private speakingApp(client: Client, named: string | undefined): string {
    const mine = this.parts.connectors?.appsOf(client) ?? [];
    const app = named ?? this.actingApp(client);
    if (mine.length > 0 && !mine.includes(app)) {
      throw new BadRequestError(`${app} isn't registered on this connection`);
    }
    return app;
  }

  private send(client: Client, envelope: Envelope): void {
    try {
      client.transport.send(JSON.stringify(envelope));
    } catch (err) {
      this.log.warn(`send to ${client.name ?? "client"} failed: ${String(err)}`);
    }
  }

  private fail(client: Client, id: string | undefined, code: ErrorCode, message: string): void {
    const envelope: Envelope = { topic: "bus.error", payload: { code, message } };
    if (id !== undefined) envelope.id = id;
    this.send(client, envelope);
  }

  private receive(client: Client, frame: string): void {
    let parsed: unknown;
    try {
      parsed = JSON.parse(frame);
    } catch {
      this.fail(client, undefined, "bad_request", "frame is not valid JSON");
      return;
    }
    const result = validateEnvelope(parsed);
    if (!result.ok) {
      this.fail(client, frameId(parsed), "bad_request", result.error);
      return;
    }
    const msg = result.value;
    if (client.name === undefined && msg.topic !== "bus.hello") {
      this.fail(client, "id" in msg ? msg.id : undefined, "bad_request", "send bus.hello first");
      return;
    }
    const started = performance.now();
    try {
      this.handle(client, msg);
    } catch (err) {
      const id = "id" in msg ? msg.id : undefined;
      if (err instanceof NotFoundError) this.fail(client, id, "not_found", err.message);
      else if (err instanceof BadRequestError) this.fail(client, id, "bad_request", err.message);
      else {
        this.log.error(`handling ${msg.topic}: ${String(err)}`);
        this.fail(client, id, "internal", String(err));
      }
    } finally {
      this.measure(client, msg, performance.now() - started);
    }
  }

  /** Counts the request's time toward the window, and logs it when it held the daemon up. */
  private measure(client: Client, msg: Envelope, ms: number): void {
    const key = `${msg.topic} (${client.name ?? "client"})`;
    const entry = this.load.get(key) ?? { count: 0, ms: 0 };
    entry.count++;
    entry.ms += ms;
    this.load.set(key, entry);
    if (ms < SLOW_REQUEST_MS) return;
    const payload: unknown = "payload" in msg ? msg.payload : undefined;
    const named =
      typeof payload === "object" && payload !== null && "session" in payload
        ? payload.session
        : undefined;
    const what = typeof named === "string" ? `${key} ${named}` : key;
    this.log.warn(`slow request: ${what} took ${Math.round(ms)}ms`);
  }

  /**
   * Answers a request when the work is done (with the envelope it made, else an ack), or fails
   * it with what went wrong.
   */
  private settle(client: Client, id: string | undefined, work: Promise<Envelope | void>): void {
    work.then(
      (reply) => {
        if (reply) this.send(client, reply);
        else if (id !== undefined) this.send(client, { topic: "bus.ack", id });
      },
      (err: unknown) => this.failed(client, id, err),
    );
  }

  /**
   * A new session that runs as an agent definition from the start: its settings are logged and
   * its instructions are in force before it is told about. One whose definition can't be
   * applied (its harness is gone) is not left behind empty.
   */
  private async createAs(
    id: string,
    params: { cwd?: string; title?: string },
    agent: string,
    runAs: (session: string, agent: string) => Promise<void>,
  ): Promise<Envelope> {
    const created = this.sessions.create({ ...params, plain: true });
    try {
      await runAs(created.id, agent);
    } catch (err) {
      if (this.sessions.removable(created.id)) this.sessions.remove(created.id);
      throw err;
    }
    const info = this.sessions.info(created.id) ?? created;
    return { topic: "session.info", id, payload: info };
  }

  /** Fails a request with the error's kind. */
  private failed(client: Client, id: string | undefined, err: unknown): void {
    if (err instanceof NotFoundError) this.fail(client, id, "not_found", err.message);
    else if (err instanceof BadRequestError) this.fail(client, id, "bad_request", err.message);
    else {
      this.log.error(`request ${id ?? "-"}: ${String(err)}`);
      this.fail(client, id, "internal", String(err));
    }
  }

  private handle(client: Client, msg: Envelope): void {
    switch (msg.topic) {
      case "bus.hello":
        if (msg.payload.protocol !== PROTOCOL_VERSION) {
          const message = `daemon speaks protocol ${PROTOCOL_VERSION}, client sent ${msg.payload.protocol}`;
          this.fail(client, undefined, "unsupported_protocol", message);
          return;
        }
        client.name = msg.payload.client;
        this.send(client, {
          topic: "bus.welcome",
          payload: {
            protocol: PROTOCOL_VERSION,
            daemonVersion: this.info.version,
            pid: this.info.pid,
            startedAt: this.info.startedAt,
          },
        });
        if (this.parts.focus) {
          this.send(client, { topic: "agent.focus", payload: this.parts.focus.current() });
        }
        if (this.parts.theme) this.send(client, { topic: "theme", payload: this.parts.theme });
        if (this.parts.userSettings) {
          this.send(client, { topic: "user.settings", payload: this.parts.userSettings.get() });
        }
        return;
      case "session.create": {
        const { agent, ...params } = msg.payload;
        if (agent === undefined) {
          this.send(client, {
            topic: "session.info",
            id: msg.id,
            payload: this.sessions.create(params),
          });
          return;
        }
        // An unknown name is refused before a session exists.
        const { agents, runAs } = this.parts;
        if (!agents || !runAs) throw new BadRequestError("this daemon has no agent definitions");
        if (!findAgent(agents(params.cwd), agent)) {
          throw new BadRequestError(`no agent definition named ${agent}`);
        }
        this.settle(client, msg.id, this.createAs(msg.id, params, agent, runAs));
        return;
      }
      case "agents.list": {
        const { session, cwd } = msg.payload;
        let dir = cwd;
        if (session !== undefined) {
          const info = this.sessions.info(session);
          if (!info) throw new NotFoundError(`no session ${session}`);
          dir = info.cwd;
        }
        this.send(client, {
          topic: "agents.list_result",
          id: msg.id,
          payload: { agents: this.parts.agents?.(dir) ?? [] },
        });
        return;
      }
      case "session.list":
        this.send(client, {
          topic: "session.list_result",
          id: msg.id,
          payload: { sessions: this.sessions.list() },
        });
        return;
      case "session.settings": {
        const { session, known } = msg.payload;
        const { settings } = this.parts;
        if (!settings) throw new BadRequestError("this daemon has no harness settings");
        if (!this.sessions.info(session)) throw new NotFoundError(`no session ${session}`);
        settings(session, known).then(
          (harnesses) =>
            this.send(client, {
              topic: "session.settings_result",
              id: msg.id,
              payload: { harnesses },
            }),
          (err: unknown) => this.failed(client, msg.id, err),
        );
        return;
      }
      case "session.commands": {
        const { session } = msg.payload;
        const { menu } = this.parts;
        if (!menu) throw new BadRequestError("this daemon has no command menu");
        if (!this.sessions.info(session)) throw new NotFoundError(`no session ${session}`);
        this.send(client, {
          topic: "session.commands_result",
          id: msg.id,
          payload: { commands: menu(session) },
        });
        return;
      }
      case "session.subscribe": {
        const { session, fromSeq = 1, skipTypes = [], withoutResults = [], digest } = msg.payload;
        const info = this.sessions.info(session);
        if (!info) throw new NotFoundError(`no session ${session}`);
        const replay = (): SessionEventRecord[] => {
          if (digest) return this.store.readDigest(session, fromSeq, digest.commands);
          const light = skipTypes.length > 0 || withoutResults.length > 0;
          return light
            ? this.store.readLight(session, fromSeq, skipTypes, withoutResults)
            : this.store.read(session, fromSeq);
        };
        for (const record of replay()) {
          this.send(client, { topic: "session.events", payload: record });
        }
        client.subscriptions.add(session);
        this.send(client, {
          topic: "session.subscribed",
          id: msg.id,
          payload: { session: info, replayedThrough: info.lastSeq },
        });
        return;
      }
      case "session.unsubscribe":
        client.subscriptions.delete(msg.payload.session);
        this.send(client, { topic: "bus.ack", id: msg.id });
        this.releaseIfUnused(msg.payload.session);
        return;
      case "session.cancel":
        this.sessions.cancel(msg.payload.session);
        this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      case "session.unqueue": {
        const { session, app } = msg.payload;
        const inputs = this.sessions.unqueue(session, app);
        this.send(client, { topic: "session.unqueued", id: msg.id, payload: { inputs } });
        return;
      }
      case "session.input": {
        const { session, app, text, images, steer } = msg.payload;
        const command = this.parts.command?.(session, text, {
          askSecret: (title, placeholder, signal) => {
            const question: Parameters<Hub["askSecret"]>[1] = { session, title };
            if (placeholder !== undefined) question.placeholder = placeholder;
            return this.askSecret(client, question, signal);
          },
        });
        if (command) {
          if (!this.sessions.info(session)) throw new NotFoundError(`no session ${session}`);
          this.settle(client, msg.id, command);
          return;
        }
        this.deliver(session, app, text, images, steer === true);
        if (msg.id !== undefined) this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      }
      case "app.presence": {
        const { connectors } = this.parts;
        if (!connectors) {
          this.fail(client, msg.id, "bad_request", "this daemon has no connector registry");
          return;
        }
        const { id } = msg;
        connectors.presence(client, msg.payload).then(
          () => {
            if (id !== undefined) this.send(client, { topic: "bus.ack", id });
          },
          (err: unknown) => {
            if (err instanceof BadRequestError) this.fail(client, id, "bad_request", err.message);
            else this.fail(client, id, "internal", String(err));
          },
        );
        return;
      }
      case "app.context": {
        const { app, context } = msg.payload;
        if (!this.parts.connectors?.setContext(client, app, context)) {
          throw new NotFoundError(`${app} isn't registered on this connection`);
        }
        if (msg.id !== undefined) this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      }
      case "app.ask": {
        const { appAsks } = this.parts;
        if (!appAsks) throw new BadRequestError("this daemon doesn't take questions from apps");
        const app = this.speakingApp(client, msg.payload.app);
        const { id } = msg;
        appAsks.ask(client, id, app, msg.payload).then(
          (option) => {
            // The app is gone when it disconnected: nobody to tell.
            if (!this.clients.has(client)) return;
            const payload: Extract<Envelope, { topic: "app.ask_result" }>["payload"] = {};
            if (option !== undefined) payload.option = option;
            this.send(client, { topic: "app.ask_result", id, payload });
          },
          (err: unknown) => this.failed(client, id, err),
        );
        return;
      }
      case "app.ask_cancel":
        this.parts.appAsks?.withdraw(client, msg.payload.ask);
        if (msg.id !== undefined) this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      case "app.message": {
        const { appMessages } = this.parts;
        if (!appMessages) throw new BadRequestError("this daemon doesn't take messages from apps");
        appMessages.send(this.speakingApp(client, msg.payload.app), msg.payload);
        this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      }
      case "app.call": {
        const { callApp } = this.parts;
        if (!callApp) throw new BadRequestError("this daemon doesn't run apps' tools for clients");
        const { app, tool, args } = msg.payload;
        if (
          args !== undefined &&
          (typeof args !== "object" || args === null || Array.isArray(args))
        ) {
          throw new BadRequestError("app.call: args must be an object");
        }
        const { id } = msg;
        callApp(app, tool, (args ?? {}) as Record<string, unknown>).then(
          ({ error, text, structured }) => {
            const payload: { error?: boolean; text: string; structured?: unknown } = { text };
            if (error) payload.error = true;
            if (structured !== undefined) payload.structured = structured;
            this.send(client, { topic: "app.call_result", id, payload });
          },
          (err: unknown) => this.failed(client, id, err),
        );
        return;
      }
      case "app.note": {
        // What the user did in an app, for the agent's next turn; it isn't woken for it.
        const { app, session, text } = this.appText(client, msg.payload, "note");
        this.store.append(session, { type: "user_note", note: text, about: app });
        this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      }
      case "app.draft": {
        // Text for the user to send (an editor's `@path:12-30`): into the input of the clients
        // that show the session. The agent hears nothing until the user sends it.
        const { app, session, text } = this.appText(client, msg.payload, "draft");
        const envelope: Envelope = { topic: "session.draft", payload: { session, app, text } };
        for (const other of this.clients) {
          if (other !== client && other.name !== undefined) this.send(other, envelope);
        }
        this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      }
      case "agent.move":
        if (!this.parts.focus) {
          this.fail(client, msg.id, "bad_request", "this daemon doesn't track the agent's focus");
          return;
        }
        this.parts.focus.move(msg.payload, "user");
        this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      case "view.subscribe": {
        const { session, agent, tail } = msg.payload;
        if (!this.parts.views) {
          this.fail(client, msg.id, "bad_request", "this daemon has no view resolver");
          return;
        }
        if (!this.sessions.info(session)) throw new NotFoundError(`no session ${session}`);
        // Synchronous, like session.subscribe: no patch can slip between snapshot and live.
        const snapshot = this.parts.views.get(session, agent).snapshot(tail);
        client.views.add(viewKey(session, agent));
        this.send(client, { topic: "view.snapshot", id: msg.id, payload: snapshot });
        // What an app shows live for this session right now, without waiting for its next frame.
        for (const frame of this.parts.live?.current(session) ?? []) {
          this.send(client, { topic: "live.frame", payload: frame });
        }
        // Opened: whatever it finished is seen.
        if (agent === undefined && this.store.markSeen(session)) this.sessionChanged(session);
        return;
      }
      case "view.unsubscribe":
        client.views.delete(viewKey(msg.payload.session, msg.payload.agent));
        this.send(client, { topic: "bus.ack", id: msg.id });
        this.releaseIfUnused(msg.payload.session);
        return;
      case "view.page": {
        const { session, agent, before, count } = msg.payload;
        if (!this.parts.views) {
          this.fail(client, msg.id, "bad_request", "this daemon has no view resolver");
          return;
        }
        if (!this.sessions.info(session)) throw new NotFoundError(`no session ${session}`);
        const page = this.parts.views.get(session, agent).page(before, count);
        if (!page) throw new NotFoundError(`no item ${before} in the view of ${session}`);
        const payload: ViewPage = { session, items: page.items };
        if (agent !== undefined) payload.agent = agent;
        if (page.before > 0) payload.before = page.before;
        this.send(client, { topic: "view.page_result", id: msg.id, payload });
        return;
      }
      case "view.diff": {
        const { session, agent, ref, path } = msg.payload;
        if (!this.parts.views) {
          this.fail(client, msg.id, "bad_request", "this daemon has no view resolver");
          return;
        }
        if (!this.sessions.info(session)) throw new NotFoundError(`no session ${session}`);
        const lines = this.parts.views.get(session, agent).wholeDiff(ref, path);
        if (!lines) throw new NotFoundError(`no diff of ${path} in ${ref}`);
        this.send(client, {
          topic: "view.diff_result",
          id: msg.id,
          payload: { session, ref, path, lines },
        });
        return;
      }
      case "ui.action": {
        const { action } = this.parts;
        if (!action) {
          this.fail(client, msg.id, "bad_request", "this daemon doesn't handle actions");
          return;
        }
        if (!this.sessions.info(msg.payload.session)) {
          throw new NotFoundError(`no session ${msg.payload.session}`);
        }
        this.settle(client, msg.id, action(msg.payload, this.actingApp(client)));
        return;
      }
      case "connectors.list":
        this.send(client, {
          topic: "connectors.list_result",
          id: msg.id,
          payload: { connectors: this.parts.connectors?.list() ?? [] },
        });
        return;
      case "harnesses.list":
        this.send(client, {
          topic: "harnesses.list_result",
          id: msg.id,
          payload: { harnesses: this.parts.harnesses?.() ?? [] },
        });
        return;
      case "asset.put": {
        const assets = this.requireAssets();
        const { path, data, name, mime } = msg.payload;
        const params: Parameters<AssetStore["put"]>[0] = { app: client.name };
        if (path !== undefined) params.path = path;
        if (data !== undefined) params.bytes = Buffer.from(data, "base64");
        if (name !== undefined) params.name = name;
        if (mime !== undefined) params.mime = mime;
        this.send(client, { topic: "asset.info", id: msg.id, payload: assets.put(params) });
        return;
      }
      case "project.icon": {
        const assets = this.requireAssets();
        const path = this.projectIcons.find(msg.payload.cwd);
        if (!path) throw new NotFoundError(`no icon in ${msg.payload.cwd}`);
        this.send(client, {
          topic: "asset.info",
          id: msg.id,
          payload: assets.put({ path, app: client.name }),
        });
        return;
      }
      case "asset.get":
        this.send(client, {
          topic: "asset.info",
          id: msg.id,
          payload: this.requireAssets().require(msg.payload.handle),
        });
        return;
      case "asset.fetch": {
        const assets = this.requireAssets();
        const { id } = msg;
        this.settle(
          client,
          id,
          assets.fetch(msg.payload.url).then((payload) => ({ topic: "asset.info", id, payload })),
        );
        return;
      }
      case "speech.transcribe": {
        const { transcribe } = this.parts;
        if (!transcribe) throw new BadRequestError("this daemon can't transcribe speech");
        const { id } = msg;
        this.settle(
          client,
          id,
          transcribe(msg.payload).then((text) => ({ topic: "speech.text", id, payload: { text } })),
        );
        return;
      }
      case "github.call": {
        const { github } = this.parts;
        if (!github) throw new BadRequestError("this daemon has no GitHub");
        const { id } = msg;
        this.settle(
          client,
          id,
          github(msg.payload).then((value) => ({ topic: "github.result", id, payload: { value } })),
        );
        return;
      }
      case "secret.answer": {
        // Never log or echo msg.payload.value: not here, not in an error.
        const { id, value } = msg.payload;
        const pending = this.secrets.get(id);
        if (!pending) throw new NotFoundError(`no open secret question ${id}`);
        if (pending.client !== client) {
          throw new BadRequestError(`secret question ${id} was not asked of this client`);
        }
        this.secrets.delete(id);
        pending.resolve(value);
        return;
      }
      case "app.tool_result": {
        // One that nobody waits for any more (timed out, cancelled) is dropped: the app can't know.
        const pending = this.toolCalls.get(msg.id);
        if (!pending) return;
        if (pending.client !== client) {
          throw new BadRequestError(`tool call ${msg.id} was not sent to this client`);
        }
        const { error, text, structured } = msg.payload;
        const result: CallToolResult = { content: [{ type: "text", text }] };
        if (error === true) result.isError = true;
        if (isRecord(structured)) result.structuredContent = structured;
        pending.settle(result);
        return;
      }
      case "file.changed":
        this.fileChanged({ ...msg.payload, app: msg.payload.app ?? client.name }, client);
        return;
      case "terminal.open":
        this.send(client, {
          topic: "terminal.info",
          id: msg.id,
          payload: this.terminalsFor(client).open(msg.payload),
        });
        return;
      case "terminal.list":
        this.send(client, {
          topic: "terminal.list_result",
          id: msg.id,
          payload: { terminals: this.terminalsFor(client).list() },
        });
        return;
      case "terminal.attach": {
        const { terminal, scrollback } = this.terminalsFor(client).attach(msg.payload.terminal);
        // Synchronous: no output can fall between the scrollback and the live stream.
        client.terminals.add(terminal.terminal);
        this.send(client, {
          topic: "terminal.attached",
          id: msg.id,
          payload: { terminal, scrollback: Buffer.from(scrollback).toString("base64") },
        });
        return;
      }
      case "terminal.detach":
        client.terminals.delete(msg.payload.terminal);
        this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      case "terminal.input":
        this.terminalsFor(client).write(msg.payload.terminal, msg.payload.data);
        if (msg.id !== undefined) this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      case "terminal.resize": {
        const { terminal, cols, rows } = msg.payload;
        this.terminalsFor(client).resize(terminal, cols, rows);
        if (msg.id !== undefined) this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      }
      case "terminal.close":
        this.terminalsFor(client).close(msg.payload.terminal);
        this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      case "session.search": {
        if (!this.parts.search) throw new BadRequestError("this daemon has no search");
        const { query, session, limit } = msg.payload;
        const hits = this.parts.search.search(query, limit ?? 50, session);
        this.send(client, { topic: "session.search_result", id: msg.id, payload: { hits } });
        return;
      }
      case "session.branch": {
        const { info, draft } = this.sessions.branch(msg.payload.session, msg.payload.ref);
        const payload = draft === undefined ? { session: info } : { session: info, draft };
        this.send(client, { topic: "session.branched", id: msg.id, payload });
        return;
      }
      case "session.branched":
        this.fail(client, msg.id, "bad_request", "session.branched is daemon → client only");
        return;
      case "session.context": {
        const { session } = msg.payload;
        if (!this.store.getSession(session)) throw new NotFoundError(`no session ${session}`);
        const payload = contextOf(this.store.read(session));
        this.send(client, { topic: "session.context_result", id: msg.id, payload });
        return;
      }
      case "session.context_result":
        this.fail(client, msg.id, "bad_request", "session.context_result is daemon → client only");
        return;
      case "session.changes": {
        const { session } = msg.payload;
        if (!this.store.getSession(session)) throw new NotFoundError(`no session ${session}`);
        const files = changesOf(this.store.read(session));
        this.send(client, { topic: "session.changes_result", id: msg.id, payload: { files } });
        return;
      }
      case "session.change": {
        const { session, path } = msg.payload;
        const row = this.store.getSession(session);
        if (!row) throw new NotFoundError(`no session ${session}`);
        const { id } = msg;
        // The file as it is now, which the session's edits are undone on (a relative path is the
        // session's folder's).
        const answer = readFile(isAbsolute(path) ? path : join(row.cwd, path), "utf8")
          .catch(() => undefined)
          .then((current) => {
            const lines = changeOf(this.store.read(session), path, current);
            if (!lines) throw new NotFoundError(`${session} didn't change ${path}`);
            return {
              topic: "session.change_result" as const,
              id,
              payload: { session, path, lines },
            };
          });
        this.settle(client, id, answer);
        return;
      }
      case "session.changes_result":
      case "session.change_result":
        this.fail(client, msg.id, "bad_request", `${msg.topic} is daemon → client only`);
        return;
      case "session.search_result":
        this.fail(client, msg.id, "bad_request", "session.search_result is daemon → client only");
        return;
      case "spend.get": {
        if (!this.parts.spend) throw new BadRequestError("this daemon doesn't tell what it cost");
        const { days, utcOffset } = msg.payload;
        const payload = this.parts.spend(days ?? 30, utcOffset ?? 0);
        this.send(client, { topic: "spend.result", id: msg.id, payload });
        return;
      }
      case "schedule.add": {
        const prompt = this.requireSchedule().add(msg.payload);
        this.send(client, { topic: "schedule.added", id: msg.id, payload: prompt });
        return;
      }
      case "schedule.list": {
        const prompts = this.requireSchedule().list(msg.payload.session);
        this.send(client, { topic: "schedule.list_result", id: msg.id, payload: { prompts } });
        return;
      }
      case "schedule.cancel":
        this.requireSchedule().cancel(msg.payload.id);
        this.send(client, { topic: "bus.ack", id: msg.id });
        return;
      case "spend.result":
      case "schedule.added":
      case "schedule.list_result":
        this.fail(client, msg.id, "bad_request", `${msg.topic} is daemon → client only`);
        return;
      case "live.frame": {
        const live = this.requireLive();
        if (!this.parts.connectors?.appsOf(client).includes(msg.payload.app)) {
          throw new BadRequestError(`${msg.payload.app} isn't registered on this connection`);
        }
        const { sent, moved } = live.frame(client, msg.payload);
        if (moved) this.toFollowers(moved.session, { topic: "live.end", payload: moved });
        if (sent) this.toFollowers(sent.session, { topic: "live.frame", payload: sent });
        return;
      }
      case "live.end": {
        const end = this.requireLive().end(msg.payload);
        if (end) this.toFollowers(end.session, { topic: "live.end", payload: end });
        return;
      }
      case "live.control":
      case "live.input": {
        const owner = this.requireLive().ownerOf(msg.payload);
        if (!owner || !this.clients.has(owner)) {
          throw new NotFoundError(`${msg.payload.app} isn't showing ${msg.payload.stream} live`);
        }
        if (msg.topic === "live.control") {
          this.send(owner, { topic: "live.control", payload: msg.payload });
          if (msg.id !== undefined) this.send(client, { topic: "bus.ack", id: msg.id });
        } else {
          this.send(owner, { topic: "live.input", payload: msg.payload });
        }
        return;
      }
      case "app.ask_result":
      case "terminal.info":
      case "terminal.list_result":
      case "terminal.attached":
      case "terminal.output":
      case "terminal.exited":
      case "asset.info":
      case "bus.welcome":
      case "bus.ack":
      case "bus.error":
      case "session.info":
      case "session.list_result":
      case "session.settings_result":
      case "session.commands_result":
      case "agents.list_result":
      case "session.subscribed":
      case "session.events":
      case "session.removed":
      case "session.draft":
      case "app.call_result":
      case "app.tool_call":
      case "connectors.list_result":
      case "connectors.changed":
      case "agent.focus":
      case "view.snapshot":
      case "view.patch":
      case "secret.request":
      case "theme":
      case "user.settings":
      case "speech.text":
      case "github.result":
      case "view.diff_result":
        this.fail(
          client,
          "id" in msg ? msg.id : undefined,
          "bad_request",
          `${msg.topic} is daemon → client only`,
        );
        return;
    }
  }

  /** The terminals, when this client may use them. */
  private terminalsFor(client: Client): Terminals {
    const { terminals } = this.parts;
    if (!terminals) throw new BadRequestError("this daemon has no terminals");
    if (client.remote && this.parts.remoteTerminals === false) {
      throw new BadRequestError(
        "terminals are off for other devices (config.json remote.terminals)",
      );
    }
    return terminals;
  }

  /** Input that is not a command: /clear and /new, or a prompt queued for the session's agent. */
  private deliver(
    session: string,
    app: string,
    text: string,
    images: string[] | undefined,
    steer: boolean,
  ): void {
    const { focus } = this.parts;
    if (text.trim() === "/clear") {
      this.sessions.clearContext(session);
    } else if (focus && text.trim() === "/new") {
      if (!this.sessions.info(session)) throw new NotFoundError(`no session ${session}`);
      focus.fresh(session, app);
    } else {
      // Before queueing, so the turn already sees the new focus.
      focus?.followInput(session, app);
      const expanded = this.parts.expand?.(session, text);
      const sent = expanded ?? { text, shown: undefined };
      this.sessions.input(session, app, sent.text, images, sent.shown, steer);
    }
  }

  /**
   * Sends a prompt the way session.input would, with no client in front of it (a scheduled
   * one). A command that needs to ask the user for a secret gets no answer.
   */
  sendInput(session: string, app: string, text: string): void {
    if (!this.sessions.info(session)) throw new NotFoundError(`no session ${session}`);
    const command = this.parts.command?.(session, text, {
      askSecret: () => Promise.resolve(undefined),
    });
    if (command) {
      command.catch((err: unknown) => this.log.error(`${session}: ${text.trim()}: ${String(err)}`));
      return;
    }
    this.deliver(session, app, text, undefined, false);
  }

  private requireSchedule(): PromptScheduler {
    if (!this.parts.schedule) throw new BadRequestError("this daemon doesn't schedule prompts");
    return this.parts.schedule;
  }

  private requireLive(): LiveRelay<Client> {
    if (!this.parts.live) throw new BadRequestError("this daemon doesn't relay live views");
    return this.parts.live;
  }

  private requireAssets(): AssetStore {
    if (!this.parts.assets) throw new BadRequestError("this daemon has no asset store");
    return this.parts.assets;
  }
}
