// A client running an open app's tool for the user (app.call: term opening a file in nvim): the
// result comes back to it alone, and no chat records it.
import { afterEach, describe, expect, test } from "bun:test";
import type { Envelope } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { startTestDaemon, type TestDaemon } from "../src/testing.ts";
import { startMcpApp } from "./mcp-app.ts";

const cleanups: (() => Promise<void>)[] = [];
afterEach(async () => {
  for (const cleanup of cleanups.splice(0).reverse()) await cleanup();
});

async function setup(): Promise<{
  daemon: TestDaemon;
  session: string;
  call: (id: string, payload: Record<string, unknown>) => Promise<Envelope>;
  calls: { name: string; args: Record<string, unknown> }[];
}> {
  const daemon = await startTestDaemon();
  cleanups.push(() => daemon.stop());
  const session = daemon.sessions.create({}).id;
  const app = startMcpApp({
    tools: [
      {
        name: "show",
        description: "Shows a place in the code",
        inputSchema: {
          type: "object",
          properties: { path: { type: "string" }, line: { type: "integer" } },
          required: ["path", "line"],
        },
        handler: (args) => ({
          content: [{ type: "text", text: `shown ${String(args.path)}:${String(args.line)}` }],
          structuredContent: { path: args.path, line: args.line },
        }),
      },
      {
        name: "broken",
        description: "Fails",
        inputSchema: { type: "object", properties: {} },
        handler: () => ({ isError: true, content: [{ type: "text", text: "it broke" }] }),
      },
    ],
  });
  cleanups.push(() => app.close());
  await daemon.connectors.presence({}, { app: "nvim", kind: "app", open: true, mcp: app.endpoint });

  const received: Envelope[] = [];
  const term = daemon.hub.connect({
    send(frame) {
      const result = validateEnvelope(JSON.parse(frame));
      if (!result.ok) throw new Error(`daemon sent an invalid frame: ${result.error}\n${frame}`);
      received.push(result.value);
    },
  });
  term.receive(
    JSON.stringify({ topic: "bus.hello", payload: { protocol: 1, client: "terminal" } }),
  );
  const answer = (id: string): Envelope | undefined =>
    received.find(
      (e) => (e.topic === "app.call_result" || e.topic === "bus.error") && "id" in e && e.id === id,
    );
  const call = async (id: string, payload: Record<string, unknown>): Promise<Envelope> => {
    term.receive(JSON.stringify({ topic: "app.call", id, payload }));
    for (let i = 0; i < 400 && answer(id) === undefined; i++) await Bun.sleep(5);
    const got = answer(id);
    if (!got) throw new Error(`no answer to ${id}`);
    return got;
  };
  return { daemon, session, call, calls: app.calls };
}

describe("app.call", () => {
  test("runs the app's tool and answers with its result; no session records it", async () => {
    const { daemon, session, call, calls } = await setup();
    const got = await call("1", { app: "nvim", tool: "show", args: { path: "/w/a.ts", line: 12 } });
    expect(got).toEqual({
      topic: "app.call_result",
      id: "1",
      payload: { text: "shown /w/a.ts:12", structured: { path: "/w/a.ts", line: 12 } },
    });
    expect(calls).toEqual([{ name: "show", args: { path: "/w/a.ts", line: 12 } }]);
    expect(daemon.store.read(session)).toEqual([]);
  });

  test("a tool that fails answers with error and why", async () => {
    const { call } = await setup();
    const got = await call("1", { app: "nvim", tool: "broken" });
    expect(got).toEqual({
      topic: "app.call_result",
      id: "1",
      payload: { error: true, text: "it broke" },
    });
  });

  test("an app that isn't open, or a tool it hasn't, is not_found", async () => {
    const { call } = await setup();
    const none = await call("1", { app: "pad", tool: "show", args: {} });
    expect(none).toMatchObject({ topic: "bus.error", payload: { code: "not_found" } });
    const missing = await call("2", { app: "nvim", tool: "nope" });
    expect(missing).toMatchObject({ topic: "bus.error", payload: { code: "not_found" } });
  });
});
