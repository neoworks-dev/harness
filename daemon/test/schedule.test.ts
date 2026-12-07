import { afterEach, expect, test } from "bun:test";
import type { Envelope, ScheduledPrompt } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { Hub } from "../src/hub.ts";
import { silentLogger } from "../src/log.ts";
import { PromptScheduler } from "../src/schedule.ts";
import { SessionManager } from "../src/sessions.ts";
import { Spend } from "../src/spend.ts";
import { SessionStore } from "../src/store.ts";
import { FakeAgent } from "./fake-agent.ts";

const cleanups: (() => void)[] = [];
afterEach(() => {
  for (const cleanup of cleanups.splice(0)) cleanup();
});

const settle = (): Promise<unknown> => new Promise((resolve) => setTimeout(resolve, 5));

/** A scheduler on a clock the test moves, with what it sent and the timers it asked for. */
function setup(store = new SessionStore(":memory:")): {
  store: SessionStore;
  scheduler: PromptScheduler;
  world: {
    now: number;
    sent: ScheduledPrompt[];
    running: Set<string>;
    changed: string[];
    waits: number[];
  };
} {
  const world = {
    now: 1_000_000,
    sent: [] as ScheduledPrompt[],
    running: new Set<string>(),
    changed: [] as string[],
    waits: [] as number[],
  };
  if (!store.getSession("a")) store.createSession({ id: "a", cwd: "/w" });
  const scheduler = new PromptScheduler({
    store,
    send: (prompt) => world.sent.push(prompt),
    running: (session) => world.running.has(session),
    exists: (session) => store.getSession(session) !== undefined,
    changed: (session) => world.changed.push(session),
    log: silentLogger,
    now: () => world.now,
    setTimer: (_fn, ms) => world.waits.push(ms),
    clearTimer: () => {},
  });
  cleanups.push(() => scheduler.close());
  return { store, scheduler, world };
}

test("a prompt for a time is sent once that time has come, and not before", () => {
  const { scheduler, world } = setup();
  scheduler.start();
  const prompt = scheduler.add({
    session: "a",
    app: "android",
    text: "run the tests",
    at: 1_060_000,
  });
  // The timer is set for when it is due.
  expect(world.waits.at(-1)).toBe(60_000);
  world.now = 1_059_999;
  scheduler.tick();
  expect(world.sent).toEqual([]);
  world.now = 1_060_000;
  scheduler.tick();
  expect(world.sent).toEqual([prompt]);
  expect(scheduler.list()).toEqual([]);
  // Not again.
  scheduler.tick();
  expect(world.sent).toHaveLength(1);
});

test("a time already past is sent at once, as the app it was given", () => {
  const { scheduler, world } = setup();
  scheduler.start();
  scheduler.add({ session: "a", app: "android", text: "now", at: 1 });
  expect(world.sent.map((p) => [p.app, p.text])).toEqual([["android", "now"]]);
});

test("prompts waiting survive a restart, and one that came due meanwhile is sent when it starts", () => {
  const first = setup();
  first.scheduler.start();
  first.scheduler.add({ session: "a", app: "android", text: "later", at: 2_000_000 });
  first.scheduler.add({ session: "a", app: "android", text: "much later", at: 9_000_000 });
  first.scheduler.close();

  const second = setup(first.store);
  second.world.now = 2_500_000;
  expect(second.scheduler.list().map((p) => p.text)).toEqual(["later", "much later"]);
  second.scheduler.start();
  expect(second.world.sent.map((p) => p.text)).toEqual(["later"]);
  expect(second.scheduler.list().map((p) => p.text)).toEqual(["much later"]);
  // The one sent is gone from what a third start loads.
  expect(
    setup(first.store)
      .scheduler.list()
      .map((p) => p.text),
  ).toEqual(["much later"]);
});

test("a prompt for the end of the turn waits for it, behind a running turn", async () => {
  const { store, scheduler, world } = setup();
  scheduler.start();
  world.running.add("a");
  scheduler.add({ session: "a", app: "android", text: "then this", afterTurn: true });
  scheduler.add({ session: "a", app: "android", text: "and this", afterTurn: true });
  expect(world.sent).toEqual([]);
  store.append("a", { type: "turn_ended", stopReason: "end_turn" });
  await settle();
  expect(world.sent.map((p) => p.text)).toEqual(["then this", "and this"]);
  expect(scheduler.list()).toEqual([]);
});

test("another session's turn ending doesn't send it", async () => {
  const { store, scheduler, world } = setup();
  store.createSession({ id: "b", cwd: "/w" });
  scheduler.start();
  world.running.add("a");
  scheduler.add({ session: "a", app: "android", text: "wait", afterTurn: true });
  store.append("b", { type: "turn_ended", stopReason: "end_turn" });
  await settle();
  expect(world.sent).toEqual([]);
  expect(scheduler.list()).toHaveLength(1);
});

test("with no turn running there is nothing to wait for", () => {
  const { scheduler, world } = setup();
  scheduler.start();
  scheduler.add({ session: "a", app: "android", text: "go", afterTurn: true });
  expect(world.sent.map((p) => p.text)).toEqual(["go"]);
});

test("one that waited for a turn's end when the daemon stopped is sent when it starts again", () => {
  const first = setup();
  first.scheduler.start();
  first.world.running.add("a");
  first.scheduler.add({ session: "a", app: "android", text: "after", afterTurn: true });
  first.scheduler.close();

  const second = setup(first.store);
  second.scheduler.start();
  expect(second.world.sent.map((p) => p.text)).toEqual(["after"]);
});

test("a prompt can be cancelled, and a session's go with it", () => {
  const { store, scheduler, world } = setup();
  store.createSession({ id: "b", cwd: "/w" });
  scheduler.start();
  const gone = scheduler.add({ session: "a", app: "android", text: "no", at: 5_000_000 });
  scheduler.add({ session: "b", app: "android", text: "also no", at: 5_000_000 });
  scheduler.add({ session: "b", app: "android", text: "soon", at: 4_000_000 });
  expect(scheduler.list().map((p) => p.text)).toEqual(["soon", "no", "also no"]);
  expect(scheduler.list("b").map((p) => p.text)).toEqual(["soon", "also no"]);
  expect(scheduler.cancel(gone.id)).toBe(true);
  expect(scheduler.cancel(gone.id)).toBe(false);
  scheduler.forget("b");
  expect(scheduler.list()).toEqual([]);
  expect(world.changed).toContain("a");
  world.now = 10_000_000;
  scheduler.tick();
  expect(world.sent).toEqual([]);
});

test("a prompt needs a session, a text and exactly one of a time or the turn's end", () => {
  const { scheduler } = setup();
  expect(() => scheduler.add({ session: "zzz", app: "x", text: "hi", at: 1 })).toThrow();
  expect(() => scheduler.add({ session: "a", app: "x", text: "  ", at: 1 })).toThrow();
  expect(() => scheduler.add({ session: "a", app: "x", text: "hi" })).toThrow();
  expect(() =>
    scheduler.add({ session: "a", app: "x", text: "hi", at: 1, afterTurn: true }),
  ).toThrow();
});

test("over the bus: a prompt is scheduled, listed, sent as the app, and the cost is asked for", async () => {
  const store = new SessionStore(":memory:");
  const agent = new FakeAgent();
  const sessions = new SessionManager(store, agent, { defaultCwd: "/home", log: silentLogger });
  let hub: Hub | undefined;
  const scheduler = new PromptScheduler({
    store,
    send: ({ session, app, text }) => hub?.sendInput(session, app, text),
    running: (session) => sessions.info(session)?.state === "running",
    exists: (session) => sessions.info(session) !== undefined,
    changed: (session) => sessions.changed(session),
    log: silentLogger,
  });
  hub = new Hub(store, sessions, { version: "test", pid: 1, startedAt: 0 }, silentLogger, {
    schedule: scheduler,
    spend: (days, utcOffset) =>
      new Spend(store).of({ days, utcOffset, now: Date.now(), main: "fake" }),
  });
  scheduler.start();
  cleanups.push(() => {
    scheduler.close();
    hub?.close();
    store.close();
  });
  const received: Envelope[] = [];
  const handle = hub.connect({
    send(frame) {
      const result = validateEnvelope(JSON.parse(frame));
      if (!result.ok) throw new Error(`daemon sent an invalid frame: ${result.error}\n${frame}`);
      received.push(result.value);
    },
  });
  const send = (envelope: Record<string, unknown>): void =>
    handle.receive(JSON.stringify(envelope));
  send({ topic: "bus.hello", payload: { protocol: 1, client: "test" } });
  const session = sessions.create({ cwd: "/w" }).id;

  const later = Date.now() + 3_600_000;
  send({
    topic: "schedule.add",
    id: "1",
    payload: { session, app: "android", text: "tomorrow's job", at: later },
  });
  const [kept] = scheduler.list(session);
  if (!kept) throw new Error("the prompt was not kept");
  expect(kept).toMatchObject({ session, app: "android", text: "tomorrow's job", at: later });
  expect(received.find((e) => e.topic === "schedule.added")?.payload).toEqual(kept);
  send({ topic: "schedule.list", id: "2", payload: { session } });
  expect(received.find((e) => e.topic === "schedule.list_result")?.payload).toEqual({
    prompts: [kept],
  });

  // A prompt that is due goes in as the user's own input.
  send({
    topic: "schedule.add",
    id: "3",
    payload: { session, app: "android", text: "now", at: 1 },
  });
  await agent.started(1);
  expect(agent.prompts[0]?.text).toContain("now");
  expect(
    store.read(session).some((r) => r.event.type === "user_message" && r.event.app === "android"),
  ).toBe(true);
  agent.release();

  send({ topic: "schedule.cancel", id: "4", payload: { id: kept.id } });
  expect(received.at(-1)).toEqual({ topic: "bus.ack", id: "4" });
  expect(scheduler.list()).toEqual([]);

  send({ topic: "spend.get", id: "5", payload: { days: 7 } });
  const result = received.find((e) => e.topic === "spend.result");
  if (result?.topic !== "spend.result") throw new Error("no spend.result");
  expect(result.payload).toMatchObject({ total: 0, projects: [], harnesses: [] });
  expect(result.payload.days).toHaveLength(7);
});
