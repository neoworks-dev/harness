// A compaction in the chat: the context it left, and open, what the agent still knows.
import { expect, test } from "bun:test";
import type { SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { silentLogger } from "../src/log.ts";
import { SessionView, tokenCount } from "../src/view/session-view.ts";

function view(events: SessionEvent[]): SessionView {
  const v = new SessionView("s", () => undefined, silentLogger);
  for (const [i, event] of events.entries()) v.apply({ session: "s", seq: i + 1, ts: 0, event });
  return v;
}

const started: SessionEvent = {
  type: "tool_call",
  toolCallId: "c",
  title: "Compact conversation",
  kind: "think",
  status: "in_progress",
};

test("a compaction says how far the context went down, from its own numbers", () => {
  const v = view([
    started,
    {
      type: "tool_call_update",
      toolCallId: "c",
      status: "completed",
      rawOutput: { trigger: "idle", preTokens: 582788, postTokens: 18147, durationMs: 69171 },
    },
  ]);
  const item = v.snapshot().items[0];
  expect(item?.label).toBe("context reduced 583k → 18k tokens");
  expect(item?.state).toBe("done");
});

test("without numbers of its own, the usage before and after say it; open, the summary", () => {
  const v = view([
    { type: "usage", contextUsed: 400000, contextSize: 1000000 },
    { ...started, tool: "compact" },
    {
      type: "tool_call_update",
      toolCallId: "c",
      status: "completed",
      content: [{ type: "text", text: "## Kept\n\nThe plan." }],
    },
  ]);
  expect(v.snapshot().items[0]?.label).toBe("context reduced from 400k tokens");
  const ops = v.apply({
    session: "s",
    seq: 4,
    ts: 0,
    event: { type: "usage", contextUsed: 9000, contextSize: 1000000 },
  });
  const item = ops.find((op) => op.op === "set")?.item;
  expect(item?.label).toBe("context reduced 400k → 9k tokens");
  expect(JSON.stringify(item?.component)).toContain("The plan.");
});

test("a running compaction says so", () => {
  expect(view([started]).snapshot().items[0]).toMatchObject({
    label: "compacting the context…",
    state: "running",
  });
});

test("token counts read the way people say them", () => {
  expect([
    tokenCount(950),
    tokenCount(18147),
    tokenCount(1_000_000),
    tokenCount(1_240_000),
  ]).toEqual(["950", "18k", "1M", "1.2M"]);
});
