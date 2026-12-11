// An app telling the session's agent something (app.message): through the messenger, so an idle
// agent gets a turn with it, a working one reads it at its next tool call, what it hasn't read yet
// folds into one, and an app is held to a rate instead of the agents' pair limit.
import { afterEach, describe, expect, test } from "bun:test";
import type { Envelope, SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import type { ClientHandle } from "../src/hub.ts";
import { APP_RATE } from "../src/messages.ts";
import { startTestDaemon, type TestDaemon } from "../src/testing.ts";
import { FakeAgent } from "./fake-agent.ts";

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

/** A daemon whose agent holds every turn until released, a session, and Kit with its presence. */
async function setup(): Promise<{
  daemon: TestDaemon;
  agent: FakeAgent;
  session: string;
  kit: Peer;
}> {
  const agent = new FakeAgent("main");
  const daemon = await startTestDaemon({ agent });
  cleanups.push(() => daemon.stop());
  const session = daemon.sessions.create({}).id;
  const kit = connect(daemon, "kit");
  kit.send({
    topic: "app.presence",
    id: "p",
    payload: { app: "kit", kind: "app", title: "Kit", open: true },
  });
  await until(() => kit.reply("bus.ack", "p") !== undefined);
  return { daemon, agent, session, kit };
}

/** Sends app.message and waits for the ack (or the error) with its id. */
async function message(
  kit: Peer,
  id: string,
  text: string,
  extra: Record<string, unknown> = {},
): Promise<Envelope> {
  kit.send({ topic: "app.message", id, payload: { text, ...extra } });
  await until(
    () => kit.reply("bus.ack", id) !== undefined || kit.reply("bus.error", id) !== undefined,
  );
  const answer = kit.reply("bus.ack", id) ?? kit.reply("bus.error", id);
  if (!answer) throw new Error(`no answer to ${id}`);
  return answer;
}

type AgentMessage = Extract<SessionEvent, { type: "agent_message" }>;
const logged = (daemon: TestDaemon, session: string): AgentMessage[] =>
  daemon.store
    .read(session)
    .map((r) => r.event)
    .filter((e): e is AgentMessage => e.type === "agent_message");

/** What an ACP agent's next tool call returns: the neo tool's result with its messages after. */
async function nextToolResult(daemon: TestDaemon, session: string): Promise<string> {
  const result = await daemon.gateway.call("tools_search", { query: "none" }, undefined, {
    session,
    text: true,
  });
  return result.content
    .filter((part) => part.type === "text")
    .map((part) => part.text)
    .join("\n");
}

describe("app.message", () => {
  test("an idle agent gets a turn with the message, and the chat shows it as kit → main", async () => {
    const { daemon, agent, session, kit } = await setup();
    const ack = await message(kit, "1", "The customer replied: it still fails.", { session });
    expect(ack).toEqual({ topic: "bus.ack", id: "1" });

    await agent.started(1);
    expect(agent.prompts[0]).toMatchObject({ app: "agents" });
    expect(agent.prompts[0]?.text).toBe(
      '<message from="kit">\nThe customer replied: it still fails.\n</message>',
    );
    expect(logged(daemon, session)).toEqual([
      {
        type: "agent_message",
        from: "kit",
        to: "main",
        text: "The customer replied: it still fails.",
      },
    ]);
    const labels = daemon.views
      .get(session)
      .snapshot()
      .items.map((item) => item.label);
    expect(labels).toContain("message: kit → main");
    agent.release();
    await daemon.sessions.idle(session);
  });

  test("a working agent reads it at its next tool call and isn't woken again", async () => {
    const { daemon, agent, session, kit } = await setup();
    daemon.sessions.input(session, "cli", "go");
    await agent.started(1);

    await message(kit, "1", "A reply came in.", { session });
    expect(agent.prompts).toHaveLength(1);
    const result = await nextToolResult(daemon, session);
    expect(result).toContain('<message from="kit">\nA reply came in.\n</message>');
    // Read once: the next call has nothing, and the turn's end starts nothing.
    expect(await nextToolResult(daemon, session)).not.toContain("A reply came in.");
    agent.release();
    await daemon.sessions.idle(session);
    expect(agent.prompts).toHaveLength(1);
  });

  test("messages main hasn't read fold into one, each still logged", async () => {
    const { daemon, agent, session, kit } = await setup();
    daemon.sessions.input(session, "cli", "go");
    await agent.started(1);

    await message(kit, "1", "first", { session });
    await message(kit, "2", "second", { session });
    await message(kit, "3", "third", { session });
    expect(logged(daemon, session).map((m) => m.text)).toEqual(["first", "second", "third"]);
    const result = await nextToolResult(daemon, session);
    expect(result).toContain('<message from="kit">\nfirst\n\nsecond\n\nthird\n</message>');
    expect(result.match(/<message /g)).toHaveLength(1);
    agent.release();
    await daemon.sessions.idle(session);
  });

  test("over the rate it is refused with the reason, and what was sent stays queued", async () => {
    const { daemon, agent, session, kit } = await setup();
    daemon.sessions.input(session, "cli", "go");
    await agent.started(1);

    for (let i = 0; i < APP_RATE; i++) {
      expect((await message(kit, `m${i}`, `n ${i}`, { session })).topic).toBe("bus.ack");
    }
    const refused = await message(kit, "over", "one too many", { session });
    expect(refused).toMatchObject({
      topic: "bus.error",
      id: "over",
      payload: { code: "bad_request" },
    });
    expect(JSON.stringify(refused)).toContain("in the last minute");
    expect(logged(daemon, session)).toHaveLength(APP_RATE);
    const result = await nextToolResult(daemon, session);
    expect(result).not.toContain("one too many");
    expect(result).toContain("n 5");
    agent.release();
    await daemon.sessions.idle(session);
  });

  test("an app the connection didn't register is refused; so is an unknown session or empty text", async () => {
    const { daemon, session, kit } = await setup();
    expect(await message(kit, "1", "hi", { session, app: "other" })).toMatchObject({
      topic: "bus.error",
      payload: { code: "bad_request" },
    });
    expect(await message(kit, "2", "hi", { session: "s_nope" })).toMatchObject({
      topic: "bus.error",
      payload: { code: "not_found" },
    });
    expect(await message(kit, "3", "  ", { session })).toMatchObject({
      topic: "bus.error",
      payload: { code: "bad_request" },
    });
    expect(logged(daemon, session)).toEqual([]);
    // A connection that registered nothing is its client name, as it is for app.ask.
    const plain = connect(daemon, "plain");
    plain.send({ topic: "app.message", id: "4", payload: { text: "hi", session } });
    await until(() => plain.reply("bus.ack", "4") !== undefined);
    expect(logged(daemon, session)).toMatchObject([{ from: "plain", to: "main" }]);
  });

  test("without a session it goes to the agent's current one", async () => {
    const { daemon, agent, session, kit } = await setup();
    const current = daemon.focus.current().session;
    expect(current).not.toBe(session);
    await message(kit, "1", "for the current one");
    await agent.started(1);
    expect(logged(daemon, current)).toMatchObject([{ from: "kit", to: "main" }]);
    expect(logged(daemon, session)).toEqual([]);
    expect(agent.prompts[0]?.text).toContain("for the current one");
    agent.release();
    await daemon.sessions.idle(current);
  });
});
