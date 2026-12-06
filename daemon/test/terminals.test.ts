import { afterEach, expect, test } from "bun:test";
import type { Envelope } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { Hub } from "../src/hub.ts";
import { silentLogger } from "../src/log.ts";
import { SessionManager } from "../src/sessions.ts";
import { SessionStore } from "../src/store.ts";
import { type Pty, Scrollback, type SpawnPty, Terminals } from "../src/terminals.ts";
import { FakeAgent } from "./fake-agent.ts";

const cleanups: (() => void)[] = [];
afterEach(() => {
  for (const cleanup of cleanups.splice(0)) cleanup();
});

function hubWith(terminals: Terminals, remoteTerminals?: boolean): Hub {
  const store = new SessionStore(":memory:");
  const sessions = new SessionManager(store, new FakeAgent(), {
    defaultCwd: "/tmp",
    log: silentLogger,
  });
  const parts = remoteTerminals === undefined ? { terminals } : { terminals, remoteTerminals };
  const hub = new Hub(
    store,
    sessions,
    { version: "test", pid: 1, startedAt: 0 },
    silentLogger,
    parts,
  );
  cleanups.push(() => {
    terminals.closeAll();
    hub.close();
  });
  return hub;
}

interface Client {
  received: Envelope[];
  send(envelope: Record<string, unknown>): void;
  close(): void;
  /** The reply to request `id`. */
  reply(id: string): Envelope | undefined;
  /** Everything a terminal printed to this client, decoded. */
  printed(terminal: string): string;
}

function connect(hub: Hub, remote = false): Client {
  const received: Envelope[] = [];
  const handle = hub.connect(
    {
      send(frame) {
        const result = validateEnvelope(JSON.parse(frame));
        if (!result.ok) throw new Error(`invalid frame: ${result.error}\n${frame}`);
        received.push(result.value);
      },
    },
    { remote },
  );
  const send = (envelope: Record<string, unknown>): void =>
    handle.receive(JSON.stringify(envelope));
  send({ topic: "bus.hello", payload: { protocol: 1, client: "test" } });
  return {
    received,
    send,
    close: () => handle.closed(),
    reply: (id) => received.find((e) => "id" in e && e.id === id),
    printed: (terminal) =>
      received
        .map((e) => {
          if (e.topic === "terminal.attached" && e.payload.terminal.terminal === terminal) {
            return Buffer.from(e.payload.scrollback, "base64").toString();
          }
          if (e.topic === "terminal.output" && e.payload.terminal === terminal) {
            return Buffer.from(e.payload.data, "base64").toString();
          }
          return "";
        })
        .join(""),
  };
}

async function until(check: () => boolean, ms = 5000): Promise<void> {
  const end = Date.now() + ms;
  while (!check()) {
    if (Date.now() > end) throw new Error("timed out");
    await Bun.sleep(10);
  }
}

/** A shell that only records: what it was sent, its size, and an exit to trigger. */
function fakeSpawn(): { spawn: SpawnPty; written: string[]; exit: (code: number) => void } {
  const written: string[] = [];
  let exit: (code: number | null) => void = () => {};
  const spawn: SpawnPty = () => {
    const pty: Pty = {
      write: (data) => written.push(data),
      resize: () => {},
      kill: () => exit(null),
      exited: new Promise((resolve) => {
        exit = resolve;
      }),
    };
    return pty;
  };
  return { spawn, written, exit: (code) => exit(code) };
}

test("the scrollback keeps the latest bytes", () => {
  const scrollback = new Scrollback(5);
  scrollback.push(new TextEncoder().encode("abc"));
  scrollback.push(new TextEncoder().encode("defg"));
  expect(new TextDecoder().decode(scrollback.bytes())).toBe("cdefg");
});

test("a shell opened over the bus runs, prints, resizes, comes back on attach and closes", async () => {
  const hub = hubWith(new Terminals({ shell: "/bin/sh" }));
  const a = connect(hub);
  a.send({ topic: "terminal.open", id: "1", payload: { cwd: "/tmp", cols: 80, rows: 24 } });
  const opened = a.reply("1");
  if (opened?.topic !== "terminal.info") throw new Error(JSON.stringify(opened));
  const id = opened.payload.terminal;
  expect(opened.payload).toMatchObject({ cwd: "/tmp", shell: "/bin/sh", cols: 80, rows: 24 });

  a.send({ topic: "terminal.attach", id: "2", payload: { terminal: id } });
  // Arithmetic, so the answer differs from the echoed command.
  a.send({ topic: "terminal.input", payload: { terminal: id, data: "echo neo-$((40+2))\r" } });
  await until(() => a.printed(id).includes("neo-42"));

  a.send({ topic: "terminal.resize", id: "3", payload: { terminal: id, cols: 50, rows: 30 } });
  a.send({ topic: "terminal.input", payload: { terminal: id, data: "stty size\r" } });
  await until(() => a.printed(id).includes("30 50"));

  // Another device attaches later and gets the screen so far.
  const b = connect(hub);
  b.send({ topic: "terminal.attach", id: "4", payload: { terminal: id } });
  expect(b.printed(id)).toContain("neo-42");

  a.send({ topic: "terminal.close", id: "5", payload: { terminal: id } });
  await until(() => b.received.some((e) => e.topic === "terminal.exited"));
  b.send({ topic: "terminal.list", id: "6" });
  expect(b.reply("6")).toMatchObject({ payload: { terminals: [] } });
});

test("a terminal outlives the client that opened it; its exit code reaches those attached", async () => {
  const fake = fakeSpawn();
  const hub = hubWith(new Terminals({ spawn: fake.spawn, home: "/tmp" }));
  const a = connect(hub);
  a.send({ topic: "terminal.open", id: "1", payload: { cols: 80, rows: 24 } });
  a.close();

  const b = connect(hub);
  b.send({ topic: "terminal.list", id: "2" });
  const list = b.reply("2");
  if (list?.topic !== "terminal.list_result") throw new Error(JSON.stringify(list));
  const id = list.payload.terminals[0]?.terminal ?? "";
  expect(list.payload.terminals[0]?.cwd).toBe("/tmp");
  b.send({ topic: "terminal.attach", id: "3", payload: { terminal: id } });
  b.send({ topic: "terminal.input", id: "4", payload: { terminal: id, data: "exit\r" } });
  expect(fake.written).toEqual(["exit\r"]);
  fake.exit(3);
  await until(() => b.received.some((e) => e.topic === "terminal.exited"));
  expect(b.received.at(-1)).toEqual({
    topic: "terminal.exited",
    payload: { terminal: id, code: 3 },
  });
});

test("other devices get no terminals when remote.terminals is off; this machine still does", () => {
  const hub = hubWith(new Terminals({ spawn: fakeSpawn().spawn }), false);
  const phone = connect(hub, true);
  phone.send({ topic: "terminal.open", id: "1", payload: { cwd: "/tmp", cols: 80, rows: 24 } });
  expect(phone.reply("1")).toMatchObject({ topic: "bus.error", payload: { code: "bad_request" } });
  const local = connect(hub);
  local.send({ topic: "terminal.open", id: "1", payload: { cwd: "/tmp", cols: 80, rows: 24 } });
  expect(local.reply("1")?.topic).toBe("terminal.info");
});

test("a terminal can't start in a directory that isn't one", () => {
  const hub = hubWith(new Terminals({ spawn: fakeSpawn().spawn }));
  const c = connect(hub);
  c.send({ topic: "terminal.open", id: "1", payload: { cwd: "relative", cols: 80, rows: 24 } });
  c.send({
    topic: "terminal.open",
    id: "2",
    payload: { cwd: "/nope/nothing", cols: 80, rows: 24 },
  });
  c.send({ topic: "terminal.input", id: "3", payload: { terminal: "t_none", data: "x" } });
  expect(c.reply("1")).toMatchObject({ payload: { code: "bad_request" } });
  expect(c.reply("2")).toMatchObject({ payload: { code: "bad_request" } });
  expect(c.reply("3")).toMatchObject({ payload: { code: "not_found" } });
});
