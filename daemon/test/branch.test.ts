// session.branch: a new chat that knows the conversation up to a message of another.
import { expect, test } from "bun:test";
import type { SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { branchEvents, seqOfRef } from "../src/branch.ts";
import { silentLogger } from "../src/log.ts";
import { SessionManager } from "../src/sessions.ts";
import { SessionStore } from "../src/store.ts";
import { FakeAgent } from "./fake-agent.ts";

/** Two turns: seq 1 harness handle, 2 first prompt, 3 reply, 4 end, 5 second prompt, 6 reply, 7 end. */
const log: SessionEvent[] = [
  { type: "harness_message", harness: "claude", message: { acpSession: "a" } },
  { type: "user_message", app: "phone", text: "first" },
  { type: "agent_message_chunk", messageId: "r1", text: "one" },
  { type: "turn_ended", stopReason: "end_turn" },
  { type: "user_message", app: "phone", text: "second" },
  { type: "agent_message_chunk", messageId: "r2", text: "two" },
  { type: "turn_ended", stopReason: "end_turn" },
];
const records = log.map((event, i) => ({ session: "s", seq: i + 1, ts: i, event }));

test("a view item's ref names the event it starts at", () => {
  expect(seqOfRef(records, "u5")).toBe(5);
  expect(seqOfRef(records, "m-r2")).toBe(6);
  expect(seqOfRef(records, "u99")).toBeUndefined();
  expect(seqOfRef(records, "m-nope")).toBeUndefined();
});

test("at a reply, the branch keeps its turn; at a prompt, what came before and the prompt to rewrite", () => {
  const atReply = branchEvents(records, 3);
  expect(atReply.events.map((r) => r.seq)).toEqual([2, 3, 4]);
  expect(atReply.draft).toBeUndefined();

  const atPrompt = branchEvents(records, 5);
  expect(atPrompt.events.map((r) => r.seq)).toEqual([2, 3, 4]);
  expect(atPrompt.draft).toBe("second");
});

test("the branch is a new chat in the same folder with the kept log and where it came from", () => {
  const store = new SessionStore(":memory:");
  const sessions = new SessionManager(store, new FakeAgent(), {
    defaultCwd: "/",
    log: silentLogger,
  });
  const first = sessions.create({ cwd: "/work", title: "Fix CI" });
  for (const event of log) store.append(first.id, event);

  const { info, draft } = sessions.branch(first.id, "m-r1");
  expect(draft).toBeUndefined();
  expect(info).toMatchObject({ cwd: "/work", title: "Fix CI (branch)" });
  const copied = store.read(info.id).map((r) => r.event);
  expect(copied.some((e) => e.type === "harness_message")).toBe(false);
  expect(copied.filter((e) => e.type === "user_message")).toHaveLength(1);
  expect(copied.at(-1)).toEqual({ type: "notice", text: "Branched from “Fix CI”" });
  // The first chat is as it was.
  expect(store.read(first.id)).toHaveLength(log.length);

  expect(() => sessions.branch(first.id, "u42")).toThrow();
});
