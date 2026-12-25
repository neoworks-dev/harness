import { describe, expect, test } from "bun:test";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type {
  AgentMessageChunk,
  SessionEvent,
  SessionEventRecord,
  ToolCall,
  ToolCallUpdate,
} from "@neoworks-dev/neo-protocol/types";
import { SessionStore } from "../src/store.ts";

const chunk = (text: string): AgentMessageChunk => ({
  type: "agent_message_chunk",
  messageId: "m",
  text,
});

describe("SessionStore", () => {
  test("deleteSession removes the session and its log, and leaves the others", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "gone", cwd: "/" });
    store.createSession({ id: "kept", cwd: "/" });
    store.append("gone", chunk("a"));
    store.append("kept", { type: "user_message", app: "cli", text: "hi" });
    expect(store.hasEventOfType("kept", "user_message")).toBe(true);
    expect(store.hasEventOfType("gone", "user_message")).toBe(false);

    store.deleteSession("gone");

    expect(store.getSession("gone")).toBeUndefined();
    expect(store.read("gone")).toEqual([]);
    expect(store.listSessions().map((row) => row.id)).toEqual(["kept"]);
    expect(store.read("kept")).toHaveLength(1);
    expect(() => store.append("gone", chunk("b"))).toThrow("unknown session gone");
  });

  test("hasChildren says whether a session delegated into another", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "parent", cwd: "/" });
    store.createSession({ id: "child", cwd: "/", parent: "parent" });
    expect(store.hasChildren("parent")).toBe(true);
    expect(store.hasChildren("child")).toBe(false);
  });

  test("a title knows where it came from; one without a source is the user's", () => {
    const dir = mkdtempSync(join(tmpdir(), "neo-store-"));
    const path = join(dir, "events.db");
    const store = new SessionStore(path);
    store.createSession({ id: "a", cwd: "/", title: "Given" });
    store.createSession({ id: "b", cwd: "/" });
    expect(store.getSession("a")).toMatchObject({ title: "Given" });
    expect(store.getSession("a")?.titleSource).toBeUndefined();
    expect(store.getSession("b")?.title).toBeUndefined();
    store.setTitle("b", "The start of it", "first_line");
    expect(store.getSession("b")).toMatchObject({
      title: "The start of it",
      titleSource: "first_line",
    });
    store.setTitle("b", "Written by a model", "generated");
    store.setTitle("a", "Typed by the user");
    store.close();
    const again = new SessionStore(path);
    expect(again.getSession("b")).toMatchObject({
      title: "Written by a model",
      titleSource: "generated",
    });
    expect(again.getSession("a")?.titleSource).toBeUndefined();
    again.close();
  });

  test("sequence numbers start at 1 and are gap-free per session", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "a", cwd: "/" });
    store.createSession({ id: "b", cwd: "/" });
    const seqs = { a: [] as number[], b: [] as number[] };
    for (let i = 0; i < 50; i++) {
      const id = i % 3 === 0 ? "b" : "a";
      seqs[id].push(store.append(id, chunk(String(i))).seq);
    }
    expect(seqs.a).toEqual(seqs.a.map((_, i) => i + 1));
    expect(seqs.b).toEqual(seqs.b.map((_, i) => i + 1));
    expect(store.getSession("a")?.lastSeq).toBe(seqs.a.length);
  });

  test("read returns events from a seq, in order, with their payloads", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "a", cwd: "/" });
    for (const t of ["x", "y", "z"]) store.append("a", chunk(t), 1000);
    expect(store.read("a", 2)).toEqual([
      { session: "a", seq: 2, ts: 1000, event: chunk("y") },
      { session: "a", seq: 3, ts: 1000, event: chunk("z") },
    ]);
    expect(store.read("a", 4)).toEqual([]);
  });

  test("readLight skips the given types and drops what calls of the given kinds returned", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "a", cwd: "/" });
    const call = (id: string, kind: "read" | "execute"): SessionEventRecord =>
      store.append("a", { type: "tool_call", toolCallId: id, title: id, kind, status: "pending" });
    const result = (id: string): SessionEventRecord =>
      store.append("a", {
        type: "tool_call_update",
        toolCallId: id,
        status: "completed",
        content: [{ type: "text", text: "lots" }],
        rawOutput: "lots",
      });
    store.append("a", chunk("hi"));
    call("r", "read");
    call("x", "execute");
    result("r");
    result("x");

    const light = store.readLight("a", 1, ["agent_message_chunk"], ["read"]);
    expect(light.map((r) => r.seq)).toEqual([2, 3, 4, 5]);
    expect(light[2]?.event).toEqual({
      type: "tool_call_update",
      toolCallId: "r",
      status: "completed",
    });
    expect(light[3]?.event).toEqual(store.read("a", 5)[0]?.event);
    // With nothing to leave out it reads what read does.
    expect(store.readLight("a", 1, [], [])).toEqual(store.read("a"));
  });

  test("readDigest keeps the last commands whole, each changed file once and the newest usage", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "a", cwd: "/" });
    const call = (id: string, kind: "read" | "edit" | "execute", agent?: string): void => {
      const event: ToolCall = {
        type: "tool_call",
        toolCallId: id,
        title: id,
        kind,
        status: "pending",
        rawInput: { of: id },
      };
      if (agent !== undefined) event.agent = agent;
      store.append("a", event);
    };
    const result = (id: string, content: ToolCallUpdate["content"]): void => {
      store.append("a", {
        type: "tool_call_update",
        toolCallId: id,
        status: "completed",
        content,
        rawOutput: "lots",
      });
    };
    const text = [{ type: "text" as const, text: "lots" }];
    const created = [{ type: "diff" as const, path: "new.ts", newText: "new" }];
    const edited = [{ type: "diff" as const, path: "new.ts", oldText: "new", newText: "newer" }];
    store.append("a", { type: "user_message", app: "cli", text: "hi" }); // 1
    store.append("a", { type: "usage", cost: 1 }); // 2
    call("x1", "execute"); // 3
    result("x1", text); // 4
    call("e1", "edit"); // 5
    result("e1", created); // 6
    result("e1", edited); // 7: listed already
    call("e2", "edit", "claude"); // 8
    result("e2", edited); // 9: by another agent
    store.append("a", { type: "usage", agent: "claude", cost: 5 }); // 10
    call("x2", "execute"); // 11
    call("r", "read"); // 12
    result("r", text); // 13
    result("x2", text); // 14
    store.append("a", { type: "usage", cost: 2 }); // 15
    store.append("a", chunk("bye")); // 16

    const got = store.readDigest("a", 1, 1);
    expect(got.map((r) => r.seq)).toEqual([1, 3, 5, 6, 8, 9, 10, 11, 12, 14, 15]);
    const event = (seq: number): SessionEvent | undefined => got.find((r) => r.seq === seq)?.event;
    expect(event(3)).not.toHaveProperty("rawInput");
    expect(event(6)).toEqual({
      type: "tool_call_update",
      toolCallId: "e1",
      content: [{ type: "diff", path: "new.ts", newText: "" }],
    });
    expect(event(9)).toMatchObject({ content: [{ path: "new.ts", oldText: "", newText: "" }] });
    // The last command, as it is in the log.
    for (const seq of [11, 14]) expect(event(seq)).toEqual(store.read("a", seq)[0]?.event);
    // No command kept, and more asked for than there are.
    expect(store.readDigest("a", 1, 0).some((r) => r.seq === 14)).toBe(false);
    expect(store.readDigest("a", 1, 9).some((r) => r.seq === 4)).toBe(true);
  });

  test("append to an unknown session throws and writes nothing", () => {
    const store = new SessionStore(":memory:");
    expect(() => store.append("nope", chunk("x"))).toThrow();
  });

  test("listeners see each record after commit, in seq order", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "a", cwd: "/" });
    const seen: SessionEventRecord[] = [];
    store.onAppend((r) => {
      // Already readable when the listener runs.
      expect(store.read("a", r.seq)[0]?.seq).toBe(r.seq);
      seen.push(r);
    });
    store.append("a", chunk("1"));
    store.append("a", chunk("2"));
    expect(seen.map((r) => r.seq)).toEqual([1, 2]);
  });

  test("sessions, events and the counter survive reopening", () => {
    const path = join(mkdtempSync(join(tmpdir(), "neo-store-")), "s.db");
    const first = new SessionStore(path);
    first.createSession({ id: "a", cwd: "/w", title: "T", now: 5 });
    first.append("a", chunk("1"), 10);
    first.append("a", chunk("2"), 20);
    first.close();

    const second = new SessionStore(path);
    expect(second.getSession("a")).toEqual({
      id: "a",
      title: "T",
      cwd: "/w",
      createdAt: 5,
      lastActivity: 20,
      lastSeq: 2,
    });
    expect(second.append("a", chunk("3")).seq).toBe(3);
    expect(second.read("a").map((r) => r.seq)).toEqual([1, 2, 3]);
    second.close();
  });

  test("listSessions orders by last activity", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "old", cwd: "/", now: 1 });
    store.createSession({ id: "new", cwd: "/", now: 2 });
    store.append("old", chunk("x"), 3);
    expect(store.listSessions().map((s) => s.id)).toEqual(["old", "new"]);
  });

  test("lastSeqOfType", () => {
    const store = new SessionStore(":memory:");
    store.createSession({ id: "a", cwd: "/" });
    expect(store.lastSeqOfType("a", "user_message")).toBe(0);
    store.append("a", { type: "user_message", app: "cli", text: "hi" });
    store.append("a", chunk("x"));
    expect(store.lastSeqOfType("a", "user_message")).toBe(1);
  });
});
