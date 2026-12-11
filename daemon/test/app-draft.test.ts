// An app's text for the user to send (app.draft: an editor's `@path:12-30`): passed on to the
// other clients as session.draft, for the one showing the session to put into its input. The
// agent hears nothing of it.
import { afterEach, describe, expect, test } from "bun:test";
import type { Envelope } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { startTestDaemon, type TestDaemon } from "../src/testing.ts";
import { FakeAgent } from "./fake-agent.ts";

const cleanups: (() => Promise<void>)[] = [];
afterEach(async () => {
  for (const cleanup of cleanups.splice(0)) await cleanup();
});

interface Peer {
  received: Envelope[];
  send(envelope: Envelope): void;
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
  return { received, send, reply };
}

async function until(done: () => boolean): Promise<void> {
  for (let i = 0; i < 200 && !done(); i++) await Bun.sleep(5);
  expect(done()).toBe(true);
}

async function setup(): Promise<{
  daemon: TestDaemon;
  agent: FakeAgent;
  session: string;
  nvim: Peer;
  term: Peer;
}> {
  const agent = new FakeAgent("main");
  const daemon = await startTestDaemon({ agent });
  cleanups.push(() => daemon.stop());
  const session = daemon.sessions.create({}).id;
  const term = connect(daemon, "terminal");
  const nvim = connect(daemon, "nvim");
  nvim.send({
    topic: "app.presence",
    id: "p",
    payload: { app: "nvim", kind: "app", title: "Neovim", open: true },
  });
  await until(() => nvim.reply("bus.ack", "p") !== undefined);
  return { daemon, agent, session, nvim, term };
}

async function draft(nvim: Peer, id: string, payload: Record<string, unknown>): Promise<Envelope> {
  nvim.send({ topic: "app.draft", id, payload: { text: "", ...payload } });
  await until(
    () => nvim.reply("bus.ack", id) !== undefined || nvim.reply("bus.error", id) !== undefined,
  );
  const answer = nvim.reply("bus.ack", id) ?? nvim.reply("bus.error", id);
  if (!answer) throw new Error(`no answer to ${id}`);
  return answer;
}

describe("app.draft", () => {
  test("the other clients get it as session.draft, from the app; the agent gets nothing", async () => {
    const { daemon, agent, session, nvim, term } = await setup();
    const ack = await draft(nvim, "1", { session, text: "@src/a.ts:12-30" });
    expect(ack).toEqual({ topic: "bus.ack", id: "1" });
    expect(term.reply("session.draft")).toEqual({
      topic: "session.draft",
      payload: { session, app: "nvim", text: "@src/a.ts:12-30" },
    });
    expect(nvim.reply("session.draft")).toBeUndefined();
    await Bun.sleep(20);
    expect(agent.prompts).toHaveLength(0);
    expect(daemon.store.read(session).map((r) => r.event.type)).not.toContain("agent_message");
  });

  test("empty text, an unknown session and an app of another connection are refused", async () => {
    const { session, nvim, term } = await setup();
    expect((await draft(nvim, "1", { session, text: "  " })).topic).toBe("bus.error");
    expect((await draft(nvim, "2", { session: "nope", text: "x" })).topic).toBe("bus.error");
    expect((await draft(nvim, "3", { session, app: "terminal", text: "x" })).topic).toBe(
      "bus.error",
    );
    expect(term.reply("session.draft")).toBeUndefined();
  });
});

describe("app.note", () => {
  test("is logged as a user_note from the app for the agent's next turn; it isn't woken", async () => {
    const { daemon, agent, session, nvim } = await setup();
    nvim.send({
      topic: "app.note",
      id: "n",
      payload: { session, text: "The user reverted a.ts:3." },
    });
    await until(() => nvim.reply("bus.ack", "n") !== undefined);
    expect(daemon.store.read(session).map((r) => r.event)).toContainEqual({
      type: "user_note",
      note: "The user reverted a.ts:3.",
      about: "nvim",
    });
    await Bun.sleep(20);
    expect(agent.prompts).toHaveLength(0);

    nvim.send({ topic: "app.note", id: "e", payload: { session, text: "" } });
    await until(() => nvim.reply("bus.error", "e") !== undefined);
  });
});
