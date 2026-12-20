import { describe, expect, test } from "bun:test";
import type { Envelope } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { ConnectorRegistry } from "../src/gateway/registry.ts";
import { Hub } from "../src/hub.ts";
import { silentLogger } from "../src/log.ts";
import { SessionManager } from "../src/sessions.ts";
import { SessionStore } from "../src/store.ts";
import { FakeAgent } from "./fake-agent.ts";

/** A hub over an in-memory store, without a focus or views. */
function setup(): { hub: Hub; store: SessionStore; sessions: SessionManager } {
  const store = new SessionStore(":memory:");
  const registry = new ConnectorRegistry(
    store,
    () => Promise.reject(new Error("no MCP in these tests")),
    silentLogger,
  );
  const sessions = new SessionManager(store, new FakeAgent(), { defaultCwd: "/", log: silentLogger });
  const hub = new Hub(store, sessions, { version: "t", pid: 1, startedAt: 0 }, silentLogger, {
    connectors: registry,
  });
  return { hub, store, sessions };
}

/** A client that said hello, keeping every frame it gets. */
function client(hub: Hub): { received: Envelope[]; send: (envelope: Record<string, unknown>) => void } {
  const received: Envelope[] = [];
  const handle = hub.connect({
    send(frame) {
      const result = validateEnvelope(JSON.parse(frame));
      if (!result.ok) throw new Error(`daemon sent an invalid frame: ${result.error}\n${frame}`);
      received.push(result.value);
    },
  });
  const send = (envelope: Record<string, unknown>): void => handle.receive(JSON.stringify(envelope));
  send({ topic: "bus.hello", payload: { protocol: 1, client: "test" } });
  return { received, send };
}

/** The ids of the sessions a client heard of through session.changed. */
function announced(received: readonly Envelope[]): string[] {
  const ids: string[] = [];
  for (const envelope of received) {
    if (envelope.topic === "session.changed") ids.push(envelope.payload.id);
  }
  return ids;
}

describe("a new session", () => {
  test("is announced to every client, not only the one that made it", async () => {
    const { hub, store } = setup();
    const creator = client(hub);
    const other = client(hub);
    creator.send({ topic: "session.create", id: "1", payload: { cwd: "/repo" } });
    const created = creator.received.find((envelope) => envelope.topic === "session.info");
    if (created?.topic !== "session.info") throw new Error("no session.info for the creator");
    // session.changed is debounced by the hub.
    await Bun.sleep(400);
    expect(announced(other.received)).toContain(created.payload.id);
    hub.close();
    store.close();
  });
});
