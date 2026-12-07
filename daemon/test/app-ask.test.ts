// An app asking the user a question (app.ask): the daemon holds it as a permission request in the
// session, so `asking` counts it and any client can answer; the app gets the answer, and nothing
// when it left, withdrew the question, or the turn was cancelled.
import { afterEach, describe, expect, test } from "bun:test";
import type { Envelope, SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import type { ClientHandle } from "../src/hub.ts";
import { startTestDaemon, type TestDaemon } from "../src/testing.ts";

const cleanups: (() => Promise<void>)[] = [];
afterEach(async () => {
  for (const cleanup of cleanups.splice(0)) await cleanup();
});

interface Peer {
  received: Envelope[];
  send(envelope: Envelope): void;
  handle: ClientHandle;
  /** The newest frame with this topic (and id). */
  reply(topic: string, id?: string): Envelope | undefined;
}

function connect(daemon: TestDaemon, name: string): Peer {
  const received: Envelope[] = [];
  const handle = daemon.hub.connect({
    send(frame) {
      const result = validateEnvelope(JSON.parse(frame));
      if (!result.ok) throw new Error(`daemon sent an invalid frame: ${result.error}\n${frame}`);
      received.push(result.value);
    },
  });
  const send = (envelope: Envelope): void => handle.receive(JSON.stringify(envelope));
  send({ topic: "bus.hello", payload: { protocol: 1, client: name } });
  const reply = (topic: string, id?: string): Envelope | undefined =>
    received.findLast((e) => e.topic === topic && (id === undefined || ("id" in e && e.id === id)));
  return { received, send, handle, reply };
}

async function until(done: () => boolean): Promise<void> {
  for (let i = 0; i < 200 && !done(); i++) await Bun.sleep(5);
  expect(done()).toBe(true);
}

const OPTIONS = [
  { id: "allow", name: "Allow", kind: "allow_once" },
  { id: "deny", name: "Deny", kind: "reject_once" },
] as const;

/** A daemon, a session, a user's client and Kit as a second client with its presence. */
async function setup(): Promise<{ daemon: TestDaemon; session: string; user: Peer; kit: Peer }> {
  const daemon = await startTestDaemon();
  cleanups.push(() => daemon.stop());
  const session = daemon.sessions.create({}).id;
  const user = connect(daemon, "phone");
  const kit = connect(daemon, "kit");
  kit.send({
    topic: "app.presence",
    id: "p",
    payload: { app: "kit", kind: "app", title: "Kit", open: true },
  });
  await until(() => kit.reply("bus.ack", "p") !== undefined);
  return { daemon, session, user, kit };
}

function ask(kit: Peer, id: string, extra: Record<string, unknown> = {}): void {
  kit.send({
    topic: "app.ask",
    id,
    payload: {
      title: "Click Buy?",
      detail: "On shop.example.com",
      options: [...OPTIONS],
      ...extra,
    },
  });
}

function request(
  daemon: TestDaemon,
  session: string,
): Extract<SessionEvent, { type: "permission_request" }> {
  const found = daemon.store
    .read(session)
    .map((r) => r.event)
    .findLast((e) => e.type === "permission_request");
  if (found?.type !== "permission_request") throw new Error("no permission request was logged");
  return found;
}

function resolved(daemon: TestDaemon, session: string): SessionEvent[] {
  return daemon.store
    .read(session)
    .map((r) => r.event)
    .filter((e) => e.type === "permission_resolved");
}

function answer(user: Peer, session: string, id: string, option: string): void {
  user.send({
    topic: "ui.action",
    id: `answer-${id}`,
    payload: { session, ref: `p-${id}`, action: "neo.permit", args: { id, option } },
  });
}

describe("app.ask", () => {
  test("is a permission request in the session that counts as asking, answered by any client", async () => {
    const { daemon, session, user, kit } = await setup();
    ask(kit, "1", { session });
    await until(() => daemon.sessions.info(session)?.asking === 1);

    const question = request(daemon, session);
    expect(question).toMatchObject({
      agent: "kit",
      title: "Click Buy?",
      content: [{ type: "text", text: "On shop.example.com" }],
      details: [{ key: "App", value: "Kit" }],
      options: [...OPTIONS],
    });
    // Everybody sees it: it is a card in the session's view, with the options as buttons.
    const item = daemon.views
      .get(session)
      .snapshot()
      .items.find((i) => i.ref === `p-${question.id}`);
    expect(JSON.stringify(item?.component)).toContain("neo.permit");
    expect(kit.reply("app.ask_result")).toBeUndefined();

    answer(user, session, question.id, "allow");
    await until(() => kit.reply("app.ask_result", "1") !== undefined);
    expect(kit.reply("app.ask_result", "1")).toEqual({
      topic: "app.ask_result",
      id: "1",
      payload: { option: "allow" },
    });
    expect(resolved(daemon, session)).toEqual([
      { type: "permission_resolved", id: question.id, option: "allow", by: "phone" },
    ]);
    expect(daemon.sessions.info(session)?.asking).toBeUndefined();
  });

  test("without a session it goes to the agent's current session", async () => {
    const { daemon, session, user, kit } = await setup();
    const current = daemon.focus.current().session;
    expect(current).not.toBe(session);
    ask(kit, "1");
    await until(() => daemon.sessions.info(current)?.asking === 1);
    expect(daemon.sessions.info(session)?.asking).toBeUndefined();
    answer(user, current, request(daemon, current).id, "deny");
    await until(() => kit.reply("app.ask_result", "1") !== undefined);
    expect(kit.reply("app.ask_result", "1")).toMatchObject({ payload: { option: "deny" } });
  });

  test("a note the user adds reaches the agent", async () => {
    const { daemon, session, user, kit } = await setup();
    ask(kit, "1", { session });
    await until(() => daemon.sessions.info(session)?.asking === 1);
    const { id } = request(daemon, session);
    user.send({
      topic: "ui.action",
      id: "n",
      payload: {
        session,
        ref: `p-${id}`,
        action: "neo.permit",
        args: { id, option: "deny", note: "use the other shop" },
      },
    });
    await until(() => kit.reply("app.ask_result", "1") !== undefined);
    const notes = daemon.store.read(session).filter((r) => r.event.type === "user_note");
    expect(notes.map((r) => r.event)).toMatchObject([{ note: "use the other shop" }]);
  });

  test("is withdrawn when the app disconnects", async () => {
    const { daemon, session, kit } = await setup();
    ask(kit, "1", { session });
    await until(() => daemon.sessions.info(session)?.asking === 1);
    const { id } = request(daemon, session);
    kit.handle.closed();
    await until(() => daemon.sessions.info(session)?.asking === undefined);
    expect(resolved(daemon, session)).toEqual([{ type: "permission_resolved", id }]);
  });

  test("is withdrawn by app.ask_cancel, which only its own connection may send", async () => {
    const { daemon, session, user, kit } = await setup();
    ask(kit, "1", { session });
    await until(() => daemon.sessions.info(session)?.asking === 1);
    user.send({ topic: "app.ask_cancel", id: "x", payload: { ask: "1" } });
    await until(() => user.reply("bus.ack", "x") !== undefined);
    expect(daemon.sessions.info(session)?.asking).toBe(1);

    kit.send({ topic: "app.ask_cancel", id: "c", payload: { ask: "1" } });
    await until(() => kit.reply("app.ask_result", "1") !== undefined);
    expect(kit.reply("app.ask_result", "1")).toEqual({
      topic: "app.ask_result",
      id: "1",
      payload: {},
    });
    expect(kit.reply("bus.ack", "c")).toBeDefined();
    expect(daemon.sessions.info(session)?.asking).toBeUndefined();
    // Taking back what is already settled is no error.
    kit.send({ topic: "app.ask_cancel", id: "d", payload: { ask: "1" } });
    expect(kit.reply("bus.ack", "d")).toBeDefined();
  });

  test("is declined when the session's turn is cancelled", async () => {
    const { daemon, session, user, kit } = await setup();
    ask(kit, "1", { session });
    await until(() => daemon.sessions.info(session)?.asking === 1);
    const { id } = request(daemon, session);
    user.send({ topic: "session.cancel", id: "stop", payload: { session } });
    await until(() => kit.reply("app.ask_result", "1") !== undefined);
    expect(kit.reply("app.ask_result", "1")).toEqual({
      topic: "app.ask_result",
      id: "1",
      payload: {},
    });
    expect(resolved(daemon, session)).toEqual([{ type: "permission_resolved", id }]);
    expect(daemon.sessions.info(session)?.asking).toBeUndefined();
  });

  test("is refused for an app the connection didn't register, a bad option list or an unknown session", async () => {
    const { daemon, session, user, kit } = await setup();
    const refused = async (id: string, code: string): Promise<void> => {
      await until(() => kit.reply("bus.error", id) !== undefined);
      expect(kit.reply("bus.error", id)).toMatchObject({ payload: { code } });
    };
    ask(kit, "1", { session, app: "other" });
    await refused("1", "bad_request");
    ask(kit, "2", { session, options: [OPTIONS[0], OPTIONS[0]] });
    await refused("2", "bad_request");
    ask(kit, "3", { session: "s_nope" });
    await refused("3", "not_found");
    ask(kit, "4", { session, options: [] });
    await refused("4", "bad_request");
    // Only the daemon answers one.
    user.send({ topic: "app.ask_result", id: "5", payload: {} });
    expect(user.reply("bus.error", "5")).toMatchObject({ payload: { code: "bad_request" } });
    expect(daemon.sessions.info(session)?.asking).toBeUndefined();
  });
});
