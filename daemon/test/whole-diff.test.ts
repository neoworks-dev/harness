// view.diff: an item's diff with the whole file around the change, as of when it was made.
import { expect, test } from "bun:test";
import type { SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { silentLogger } from "../src/log.ts";
import { SessionView } from "../src/view/session-view.ts";

const old = Array.from({ length: 20 }, (_, i) => `line ${i + 1}`).join("\n");
const changed = old.replace("line 10", "line ten");

function view(events: SessionEvent[]): SessionView {
  const v = new SessionView("s", () => undefined, silentLogger);
  for (const [i, event] of events.entries()) v.apply({ session: "s", seq: i + 1, ts: 0, event });
  return v;
}

const edit: SessionEvent[] = [
  { type: "tool_call", toolCallId: "e", title: "Edit a.txt", kind: "edit", status: "in_progress" },
  {
    type: "tool_call_update",
    toolCallId: "e",
    status: "completed",
    content: [{ type: "diff", path: "/w/a.txt", oldText: old, newText: changed }],
  },
];

test("an edit's whole diff has every line of the file; the item's only those near the change", () => {
  const v = view(edit);
  const item = v.snapshot().items[0];
  if (item?.component.type !== "diff") throw new Error("no diff item");
  expect(item.component.lines.length).toBeLessThan(12);

  const whole = v.wholeDiff(item.ref, "/w/a.txt");
  if (!whole) throw new Error("no whole diff");
  expect(whole.filter((l) => l.kind === "hunk")).toHaveLength(1);
  expect(whole.filter((l) => l.kind === "context")).toHaveLength(19);
  expect(whole.find((l) => l.kind === "remove")).toMatchObject({ text: "line 10", old: 10 });
  expect(whole.find((l) => l.kind === "add")).toMatchObject({ text: "line ten", new: 10 });
});

test("no whole diff for another path or an item without one", () => {
  const v = view(edit);
  const ref = v.snapshot().items[0]?.ref ?? "";
  expect(v.wholeDiff(ref, "/w/b.txt")).toBeUndefined();
  expect(v.wholeDiff("nope", "/w/a.txt")).toBeUndefined();
});
