import { afterEach, expect, test } from "bun:test";
import type { Envelope } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import type { ConnectorRegistry } from "../src/gateway/registry.ts";
import { type Client, Hub } from "../src/hub.ts";
import { LiveRelay } from "../src/live.ts";
import { silentLogger } from "../src/log.ts";
import { SessionManager } from "../src/sessions.ts";
import { SessionStore } from "../src/store.ts";
import { FakeAgent } from "./fake-agent.ts";

const frame = { app: "kit", stream: "tab-1", data: "AAAA", width: 800, height: 600 };

test("a frame belongs to the session that called the app last, and moves with the next caller", () => {
  const relay = new LiveRelay<string>();
  expect(relay.frame("kit-conn", frame)).toEqual({});
  relay.called("kit", "s1");
  expect(relay.frame("kit-conn", frame).sent?.session).toBe("s1");
  relay.called("kit", "s2");
  const { sent, moved } = relay.frame("kit-conn", frame);
  expect(sent?.session).toBe("s2");
  expect(moved).toEqual({ app: "kit", stream: "tab-1", session: "s1" });
  expect(relay.current("s2").map((f) => f.stream)).toEqual(["tab-1"]);
  expect(relay.current("s1")).toEqual([]);
});

test("a stream ends when its app says so or its connection goes", () => {
  const relay = new LiveRelay<string>();
  relay.called("kit", "s1");
  relay.frame("kit-conn", frame);
  relay.frame("kit-conn", { ...frame, stream: "tab-2" });
  expect(relay.end({ app: "kit", stream: "tab-1" })).toEqual({
    app: "kit",
    stream: "tab-1",
    session: "s1",
  });
  expect(relay.end({ app: "kit", stream: "tab-1" })).toBeUndefined();
  expect(relay.ownerOf({ app: "kit", stream: "tab-2", take: true })).toBe("kit-conn");
  expect(relay.disconnect("kit-conn")).toEqual([{ app: "kit", stream: "tab-2", session: "s1" }]);
  expect(relay.ownerOf({ app: "kit", stream: "tab-2", take: true })).toBeUndefined();
});

// ---- Over the bus ----------------------------------------------------------------------------

const cleanups: (() => void)[] = [];
afterEach(() => {
  for (const cleanup of cleanups.splice(0)) cleanup();
});

interface TestClient {
  received: Envelope[];
  send(envelope: Record<string, unknown>): void;
  of(topic: string): Envelope[];
}

function setup(): { hub: Hub; relay: LiveRelay<Client>; owners: Set<unknown> } {
  const store = new SessionStore(":memory:");
  const sessions = new SessionManager(store, new FakeAgent(), {
    defaultCwd: "/tmp",
    log: silentLogger,
  });
  const relay = new LiveRelay<Client>();
  // The connections that registered kit: a stand-in for the registry's bookkeeping.
  const owners = new Set<unknown>();
  const connectors = {
    appsOf: (owner: object) => ["kit"].filter(() => owners.has(owner)),
    disconnect: async () => {},
    onChange: () => {},
    carryCalls: () => {},
    list: () => [],
  } as unknown as ConnectorRegistry;
  const hub = new Hub(store, sessions, { version: "test", pid: 1, startedAt: 0 }, silentLogger, {
    connectors,
    live: relay,
  });
  cleanups.push(() => hub.close());
  return { hub, relay, owners };
}

function connect(hub: Hub): TestClient & { client: () => Client } {
  const received: Envelope[] = [];
  let self: Client | undefined;
  const handle = hub.connect({
    send(text) {
      const result = validateEnvelope(JSON.parse(text));
      if (!result.ok) throw new Error(`invalid frame: ${result.error}\n${text}`);
      received.push(result.value);
    },
  });
  const send = (envelope: Record<string, unknown>): void =>
    handle.receive(JSON.stringify(envelope));
  send({ topic: "bus.hello", payload: { protocol: 1, client: "test" } });
  return {
    received,
    send,
    of: (topic) => received.filter((e) => e.topic === topic),
    // The hub's own client object, found as the newest one it holds.
    client: () => {
      self ??= [...(hub as unknown as { clients: Set<Client> }).clients].at(-1);
      if (!self) throw new Error("not connected");
      return self;
    },
  };
}

function newSession(c: TestClient): string {
  c.send({ topic: "session.create", id: "new", payload: { cwd: "/w" } });
  const info = c.received.find((e) => e.topic === "session.info");
  if (info?.topic !== "session.info") throw new Error("no session");
  return info.payload.id;
}

test("frames reach the clients following the calling session only; control goes back to the app", () => {
  const { hub, relay, owners } = setup();
  const kit = connect(hub);
  owners.add(kit.client());
  const watcher = connect(hub);
  const other = connect(hub);
  const session = newSession(watcher);
  watcher.send({ topic: "session.subscribe", id: "s", payload: { session } });

  relay.called("kit", session);
  kit.send({ topic: "live.frame", payload: frame });
  expect(watcher.of("live.frame")).toHaveLength(1);
  expect(watcher.of("live.frame")[0]).toMatchObject({ payload: { session, stream: "tab-1" } });
  expect(other.of("live.frame")).toHaveLength(0);

  watcher.send({
    topic: "live.control",
    id: "c",
    payload: { app: "kit", stream: "tab-1", take: true },
  });
  expect(kit.of("live.control")).toHaveLength(1);
  watcher.send({
    topic: "live.input",
    payload: {
      app: "kit",
      stream: "tab-1",
      events: [{ type: "pointer", action: "down", x: 10, y: 20 }],
    },
  });
  expect(kit.of("live.input")).toHaveLength(1);

  kit.send({ topic: "live.end", payload: { app: "kit", stream: "tab-1" } });
  expect(watcher.of("live.end")).toHaveLength(1);
});

test("only a connection that registered the app may stream as it", () => {
  const { hub, relay } = setup();
  const stranger = connect(hub);
  relay.called("kit", "s1");
  stranger.send({ topic: "live.frame", payload: frame });
  expect(stranger.of("bus.error")).toHaveLength(1);
});
