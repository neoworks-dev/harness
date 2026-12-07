// session.context: what fills an agent's context, from its log.
import { expect, test } from "bun:test";
import type { SessionEvent, SessionEventRecord } from "@neoworks-dev/neo-protocol/types";
import { contextOf } from "../src/context.ts";

function records(events: SessionEvent[]): SessionEventRecord[] {
  return events.map((event, i) => ({ session: "s", seq: i + 1, ts: 0, event }));
}

const read = (id: string, chars: number): SessionEvent[] => [
  {
    type: "tool_call",
    toolCallId: id,
    title: `Read ${id}.ts`,
    kind: "read",
    status: "in_progress",
  },
  {
    type: "tool_call_update",
    toolCallId: id,
    status: "completed",
    content: [{ type: "text", text: "x".repeat(chars) }],
  },
];

test("the parts are summed by what they are, the biggest first, the rest is the system's", () => {
  const ctx = contextOf(
    records([
      { type: "user_message", app: "phone", text: "u".repeat(400) },
      ...read("a", 4000),
      ...read("b", 800),
      { type: "agent_message_chunk", messageId: "m", text: "r".repeat(200) },
      { type: "agent_message_chunk", messageId: "m", text: "r".repeat(200) },
      // A subagent's work is its own context.
      { type: "agent_message_chunk", messageId: "x", text: "z".repeat(9000), agent: "helper" },
      { type: "usage", contextUsed: 5000, contextSize: 200000 },
    ]),
  );
  expect(ctx.since).toBe("start");
  expect(ctx.used).toBe(5000);
  expect(ctx.parts[0]).toMatchObject({ kind: "system", count: 0 });
  const read_ = ctx.parts.find((p) => p.kind === "read");
  expect(read_?.count).toBe(2);
  expect(read_?.tokens).toBeGreaterThan(1200);
  expect(ctx.parts.find((p) => p.kind === "agent")).toMatchObject({ tokens: 100, count: 1 });
  expect(ctx.parts.reduce((s, p) => s + p.tokens, 0)).toBe(5000);
  expect(ctx.largest[0]).toMatchObject({ kind: "read", label: "Read a.ts", seq: 2 });
});

test("a compaction starts it over with the summary, /clear with nothing", () => {
  const compacted = contextOf(
    records([
      ...read("a", 4000),
      {
        type: "tool_call",
        toolCallId: "c",
        title: "Compact conversation",
        kind: "think",
        status: "in_progress",
      },
      {
        type: "tool_call_update",
        toolCallId: "c",
        status: "completed",
        content: [{ type: "text", text: "s".repeat(400) }],
      },
    ]),
  );
  expect(compacted.since).toBe("compaction");
  expect(compacted.parts).toEqual([{ kind: "summary", tokens: 100, count: 1 }]);

  const cleared = contextOf(records([...read("a", 4000), { type: "context_cleared" }]));
  expect(cleared).toMatchObject({ since: "clear", parts: [], largest: [] });
});

test("the estimate never says more than the agent reported", () => {
  const ctx = contextOf(records([...read("a", 40000), { type: "usage", contextUsed: 1000 }]));
  expect(ctx.parts.reduce((s, p) => s + p.tokens, 0)).toBeLessThanOrEqual(1000);
  expect(ctx.parts.some((p) => p.kind === "system")).toBe(false);
});
