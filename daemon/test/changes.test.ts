// session.changes / session.change: what a session changed, from the diffs in its log.
import { expect, test } from "bun:test";
import { mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Envelope, SessionEvent, SessionEventRecord } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { changeOf, changesOf } from "../src/changes.ts";
import { Hub } from "../src/hub.ts";
import { silentLogger } from "../src/log.ts";
import { SessionManager } from "../src/sessions.ts";
import { SessionStore } from "../src/store.ts";
import { FakeAgent } from "./fake-agent.ts";

function records(events: SessionEvent[]): SessionEventRecord[] {
  return events.map((event, i) => ({ session: "s", seq: i + 1, ts: 0, event }));
}

function edit(
  id: string,
  path: string,
  oldText: string | undefined,
  newText: string,
  status: "completed" | "failed" = "completed",
  kind: "edit" | "delete" = "edit",
): SessionEvent[] {
  const diff = oldText === undefined ? { path, newText } : { path, oldText, newText };
  return [
    { type: "tool_call", toolCallId: id, title: `Edit ${path}`, kind, status: "in_progress" },
    { type: "tool_call_update", toolCallId: id, status, content: [{ type: "diff", ...diff }] },
  ];
}

const lines = (n: number, change?: Record<number, string>): string =>
  Array.from({ length: n }, (_, i) => change?.[i + 1] ?? `line ${i + 1}`).join("\n");

test("each file is counted from its first version to its last, across a /clear", () => {
  const first = lines(10);
  const second = lines(10, { 2: "two" });
  const third = lines(10, { 2: "two", 9: "nine", 10: "ten" });
  const files = changesOf(
    records([
      ...edit("a", "/w/a.ts", first, second),
      { type: "context_cleared" },
      ...edit("b", "/w/a.ts", second, third),
    ]),
  );
  expect(files).toEqual([{ path: "/w/a.ts", added: 3, removed: 3 }]);
});

test("the file changed last comes first; a created or deleted file says so", () => {
  const files = changesOf(
    records([
      ...edit("a", "/w/a.ts", "x", "y"),
      ...edit("b", "/w/new.ts", undefined, "one\ntwo"),
      ...edit("c", "/w/gone.ts", "bye\nnow", "", "completed", "delete"),
      ...edit("d", "/w/a.ts", "y", "z"),
    ]),
  );
  expect(files.map((f) => f.path)).toEqual(["/w/a.ts", "/w/gone.ts", "/w/new.ts"]);
  // Each edit counts on its own: a diff may be only the snippet it replaced.
  expect(files[0]).toEqual({ path: "/w/a.ts", added: 2, removed: 2 });
  expect(files[1]).toEqual({ path: "/w/gone.ts", added: 0, removed: 2, deleted: true });
  expect(files[2]).toEqual({ path: "/w/new.ts", added: 2, removed: 0, created: true });
});

test("failed calls, calls still running and files made and deleted again aren't listed", () => {
  const files = changesOf(
    records([
      ...edit("a", "/w/failed.ts", "x", "y", "failed"),
      { type: "tool_call", toolCallId: "p", title: "Edit", kind: "edit", status: "in_progress" },
      {
        type: "tool_call_update",
        toolCallId: "p",
        content: [{ type: "diff", path: "/w/running.ts", oldText: "x", newText: "y" }],
      },
      ...edit("b", "/w/back.ts", "x", "y"),
      ...edit("c", "/w/back.ts", "y", "x"),
      ...edit("d", "/w/temp.ts", undefined, "x"),
      ...edit("e", "/w/temp.ts", "x", "", "completed", "delete"),
      ...edit("f", "/w/kept.ts", "x", "y"),
    ]),
  );
  // An edit and its undo are two edits (snippets can't say the file is as it began).
  expect(files.map((f) => f.path)).toEqual(["/w/kept.ts", "/w/back.ts"]);
});

test("snippet edits count as their snippets; the whole file is them undone on the file as it is", () => {
  const before = lines(30);
  const now = lines(30, { 5: "five", 25: "twenty-five" });
  const log = records([
    // As Claude Code's Edit logs them: only the replaced text.
    ...edit("a", "/w/a.ts", "line 5", "five"),
    ...edit("b", "/w/a.ts", "line 25", "twenty-five"),
  ]);
  expect(changesOf(log)).toEqual([{ path: "/w/a.ts", added: 2, removed: 2 }]);
  const whole = changeOf(log, "/w/a.ts", now);
  if (!whole) throw new Error("no diff");
  expect(whole.filter((l) => l.kind === "context")).toHaveLength(28);
  expect(whole.filter((l) => l.kind === "remove").map((l) => l.text)).toEqual([
    "line 5",
    "line 25",
  ]);
  expect(before.split("\n")).toHaveLength(30);
});

test("a file changed since so the edits can't be found shows each edit's own hunks", () => {
  const log = records([...edit("a", "/w/a.ts", "line 5", "five")]);
  const whole = changeOf(log, "/w/a.ts", "something else entirely");
  expect(whole?.filter((l) => l.kind === "add").map((l) => l.text)).toEqual(["five"]);
});

test("a call's later content replaces its earlier one", () => {
  const files = changesOf(
    records([
      { type: "tool_call", toolCallId: "a", title: "Edit", kind: "edit", status: "in_progress" },
      {
        type: "tool_call_update",
        toolCallId: "a",
        content: [{ type: "diff", path: "/w/a.ts", oldText: "x", newText: "y" }],
      },
      {
        type: "tool_call_update",
        toolCallId: "a",
        status: "completed",
        content: [{ type: "diff", path: "/w/a.ts", oldText: "x", newText: "y" }],
      },
    ]),
  );
  expect(files).toEqual([{ path: "/w/a.ts", added: 1, removed: 1 }]);
});

test("the whole file as one diff from the first version to the last", () => {
  const first = lines(20);
  const second = lines(20, { 3: "three" });
  const third = lines(20, { 3: "three", 18: "eighteen" });
  const whole = changeOf(
    records([...edit("a", "/w/a.ts", first, second), ...edit("b", "/w/a.ts", second, third)]),
    "/w/a.ts",
    third,
  );
  if (!whole) throw new Error("no diff");
  expect(whole.filter((l) => l.kind === "hunk")).toHaveLength(1);
  expect(whole.filter((l) => l.kind === "context")).toHaveLength(18);
  expect(whole.filter((l) => l.kind === "add").map((l) => l.text)).toEqual(["three", "eighteen"]);
  expect(whole.find((l) => l.kind === "remove")).toMatchObject({ text: "line 3", old: 3 });
});

test("a created file is all additions, a deleted one all removals; another path has none", () => {
  const log = records([
    ...edit("a", "/w/new.ts", undefined, "one\ntwo"),
    ...edit("b", "/w/gone.ts", "bye\nnow", "", "completed", "delete"),
  ]);
  expect(changeOf(log, "/w/new.ts", "one\ntwo")?.filter((l) => l.kind === "add")).toHaveLength(2);
  const gone = changeOf(log, "/w/gone.ts", undefined);
  expect(gone?.filter((l) => l.kind === "remove")).toHaveLength(2);
  expect(gone?.some((l) => l.kind === "add")).toBe(false);
  expect(changeOf(log, "/w/other.ts", "x")).toBeUndefined();
});

test("over the bus: the files and one file's whole diff, and not_found for another", async () => {
  const store = new SessionStore(":memory:");
  const sessions = new SessionManager(store, new FakeAgent(), {
    defaultCwd: "/home",
    log: silentLogger,
  });
  const hub = new Hub(store, sessions, { version: "test", pid: 1, startedAt: 0 }, silentLogger, {});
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
  // The file as the edit left it, which the whole diff is read from.
  const dir = mkdtempSync(join(tmpdir(), "changes-"));
  const path = join(dir, "a.ts");
  writeFileSync(path, "one\n2");
  const session = sessions.create({ cwd: dir }).id;
  for (const event of edit("a", path, "one\ntwo", "one\n2")) store.append(session, event);
  const reply = async (id: string): Promise<Envelope | undefined> => {
    for (let i = 0; i < 100; i++) {
      const found = received.find((e) => "id" in e && e.id === id);
      if (found) return found;
      await Bun.sleep(5);
    }
    return undefined;
  };

  send({ topic: "session.changes", id: "1", payload: { session } });
  expect(await reply("1")).toMatchObject({
    topic: "session.changes_result",
    payload: { files: [{ path, added: 1, removed: 1 }] },
  });

  send({ topic: "session.change", id: "2", payload: { session, path } });
  const change = await reply("2");
  if (change?.topic !== "session.change_result") throw new Error("no session.change_result");
  expect(change.payload.lines.map((l) => l.kind)).toEqual(["hunk", "context", "remove", "add"]);

  send({ topic: "session.change", id: "3", payload: { session, path: join(dir, "b.ts") } });
  expect(await reply("3")).toMatchObject({ topic: "bus.error", id: "3" });
  hub.close();
  store.close();
});
