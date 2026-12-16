// An app with no MCP server (a phone) brings its tools and skills in its presence; the daemon
// sends a call to its tool back over the connection that registered it (app.tool_call, answered
// with app.tool_result).
import { afterEach, describe, expect, test } from "bun:test";
import type { AppPresence, Envelope } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { startTestDaemon, type TestDaemon } from "../src/testing.ts";

const cleanups: (() => Promise<void>)[] = [];
afterEach(async () => {
  for (const cleanup of cleanups.splice(0).reverse()) await cleanup();
});

const presence: AppPresence = {
  app: "phone",
  kind: "app",
  title: "Neo",
  open: true,
  description: "Neo on the user's phone.",
  tools: [
    {
      name: "notify",
      description: "Puts up a notification",
      inputSchema: {
        type: "object",
        properties: { title: { type: "string" } },
        required: ["title"],
      },
    },
  ],
  skills: [{ name: "answering", description: "Answering on a small screen", text: "Be short." }],
};

interface Phone {
  daemon: TestDaemon;
  /** What the daemon sent it. */
  received: Envelope[];
  send: (frame: Record<string, unknown>) => void;
  close: () => void;
  /** Registers the phone and waits for the daemon to take it. */
  register: (sent?: AppPresence) => Promise<void>;
}

function connect(daemon: TestDaemon): Phone {
  const received: Envelope[] = [];
  const handle = daemon.hub.connect({
    send(frame) {
      const result = validateEnvelope(JSON.parse(frame));
      if (!result.ok) throw new Error(`daemon sent an invalid frame: ${result.error}\n${frame}`);
      received.push(result.value);
    },
  });
  const send = (frame: Record<string, unknown>): void => handle.receive(JSON.stringify(frame));
  send({ topic: "bus.hello", payload: { protocol: 1, client: "phone" } });
  return {
    daemon,
    received,
    send,
    close: () => handle.closed(),
    register: async (sent = presence) => {
      send({ topic: "app.presence", id: `p${received.length}`, payload: sent });
      for (let i = 0; i < 200 && !received.some((e) => e.topic === "bus.ack"); i++) {
        await Bun.sleep(5);
      }
    },
  };
}

async function setup(): Promise<Phone> {
  const daemon = await startTestDaemon();
  cleanups.push(() => daemon.stop());
  return connect(daemon);
}

/** The tool calls the daemon sent, once `count` of them are in. */
async function toolCalls(
  phone: Phone,
  count: number,
): Promise<Extract<Envelope, { topic: "app.tool_call" }>[]> {
  const calls = (): Extract<Envelope, { topic: "app.tool_call" }>[] =>
    phone.received.filter((e) => e.topic === "app.tool_call");
  for (let i = 0; i < 200 && calls().length < count; i++) await Bun.sleep(5);
  return calls();
}

describe("an app that brings its own tools and skills", () => {
  test("is listed with them, and its skill loads", async () => {
    const phone = await setup();
    await phone.register();
    const info = phone.daemon.connectors.list().find((c) => c.app === "phone");
    expect(info?.connected).toBe(true);
    expect(info?.tools.map((t) => t.name)).toEqual(["phone.notify"]);
    expect(info?.skills?.map((s) => s.name)).toEqual(["answering"]);
    expect(info?.description).toBe("Neo on the user's phone.");
    const loaded = await phone.daemon.gateway.call("skills_load", {
      app: "phone",
      name: "answering",
    });
    expect(loaded.isError).toBeUndefined();
    expect(loaded.content).toEqual([{ type: "text", text: "Be short." }]);
  });

  test("a call goes to the connection that registered it, and its answer is the result", async () => {
    const phone = await setup();
    await phone.register();
    const call = phone.daemon.gateway.call("tools_call", {
      name: "phone.notify",
      args: { title: "Done" },
    });
    const [sent] = await toolCalls(phone, 1);
    expect(sent?.payload).toEqual({ app: "phone", tool: "notify", args: { title: "Done" } });
    phone.send({
      topic: "app.tool_result",
      id: sent?.id,
      payload: { text: "shown", structured: { shown: true } },
    });
    const result = await call;
    expect(result.isError).toBeUndefined();
    expect(result.content).toEqual([{ type: "text", text: "shown" }]);
    expect(result.structuredContent).toEqual({ shown: true });
  });

  test("a failed tool is an error result", async () => {
    const phone = await setup();
    await phone.register();
    const call = phone.daemon.gateway.call("tools_call", {
      name: "phone.notify",
      args: { title: "x" },
    });
    const [sent] = await toolCalls(phone, 1);
    phone.send({
      topic: "app.tool_result",
      id: sent?.id,
      payload: { error: true, text: "no permission" },
    });
    const result = await call;
    expect(result.isError).toBe(true);
    expect(result.content).toEqual([{ type: "text", text: "no permission" }]);
  });

  test("arguments are checked against its schema before the app hears of them", async () => {
    const phone = await setup();
    await phone.register();
    const result = await phone.daemon.gateway.call("tools_call", {
      name: "phone.notify",
      args: {},
    });
    expect(result.isError).toBe(true);
    expect(phone.received.some((e) => e.topic === "app.tool_call")).toBe(false);
  });

  test("a call fails when the connection closes before it answers", async () => {
    const phone = await setup();
    await phone.register();
    const call = phone.daemon.gateway.call("tools_call", {
      name: "phone.notify",
      args: { title: "x" },
    });
    await toolCalls(phone, 1);
    phone.close();
    const result = await call;
    expect(result.isError).toBe(true);
  });

  test("a call that is aborted fails, and the late answer is dropped quietly", async () => {
    const phone = await setup();
    await phone.register();
    const abort = new AbortController();
    const call = phone.daemon.gateway.call(
      "tools_call",
      { name: "phone.notify", args: { title: "x" } },
      abort.signal,
    );
    const [sent] = await toolCalls(phone, 1);
    abort.abort();
    expect((await call).isError).toBe(true);
    phone.send({ topic: "app.tool_result", id: sent?.id, payload: { text: "late" } });
    await Bun.sleep(10);
    expect(phone.received.some((e) => e.topic === "bus.error")).toBe(false);
  });

  test("another client can't answer a call it wasn't sent", async () => {
    const phone = await setup();
    await phone.register();
    const other = connect(phone.daemon);
    const call = phone.daemon.gateway.call("tools_call", {
      name: "phone.notify",
      args: { title: "x" },
    });
    const [sent] = await toolCalls(phone, 1);
    other.send({ topic: "app.tool_result", id: sent?.id, payload: { text: "mine" } });
    await Bun.sleep(10);
    expect(other.received).toContainEqual(
      expect.objectContaining({
        topic: "bus.error",
        payload: expect.objectContaining({ code: "bad_request" }),
      }),
    );
    phone.send({ topic: "app.tool_result", id: sent?.id, payload: { text: "real" } });
    expect((await call).content).toEqual([{ type: "text", text: "real" }]);
  });

  test("new tools in a later presence are a new version", async () => {
    const phone = await setup();
    await phone.register();
    const before = phone.daemon.connectors.connector("phone")?.v ?? 0;
    await phone.register({
      ...presence,
      tools: [
        ...(presence.tools ?? []),
        { name: "ping", description: "Pings", inputSchema: { type: "object" } },
      ],
    });
    for (
      let i = 0;
      i < 100 && phone.daemon.connectors.connector("phone")?.tools.length !== 2;
      i++
    ) {
      await Bun.sleep(5);
    }
    const connector = phone.daemon.connectors.connector("phone");
    expect(connector?.tools.map((t) => t.name).sort()).toEqual(["notify", "ping"]);
    expect(connector?.v).toBeGreaterThan(before);
  });

  test("when the phone is focused the session's agent hears of it as an app", async () => {
    const phone = await setup();
    await phone.register();
    const session = phone.daemon.sessions.create({}).id;
    phone.send({
      topic: "session.input",
      id: "i1",
      payload: { session, app: "phone", text: "hi" },
    });
    expect(phone.daemon.focus.current()).toMatchObject({ session, app: "phone" });
    const snapshot = phone.daemon.connectors.snapshot().find((c) => c.app === "phone");
    expect(snapshot).toMatchObject({
      kind: "app",
      tools: ["notify"],
      description: "Neo on the user's phone.",
      skills: [{ name: "answering", description: "Answering on a small screen" }],
    });
  });
});
