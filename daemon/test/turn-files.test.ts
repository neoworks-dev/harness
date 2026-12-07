// A turn's changed files: one card at its end, and Revert per file.
import { expect, test } from "bun:test";
import { mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { silentLogger } from "../src/log.ts";
import { Review } from "../src/review.ts";
import { SessionStore } from "../src/store.ts";
import { SessionView } from "../src/view/session-view.ts";

function edit(
  id: string,
  path: string,
  oldText: string | undefined,
  newText: string,
): SessionEvent[] {
  return [
    {
      type: "tool_call",
      toolCallId: id,
      title: `Edit ${path}`,
      kind: "edit",
      status: "in_progress",
    },
    {
      type: "tool_call_update",
      toolCallId: id,
      status: "completed",
      content: [
        oldText === undefined
          ? { type: "diff", path, newText }
          : { type: "diff", path, oldText, newText },
      ],
    },
  ];
}

function turn(dir: string): SessionEvent[] {
  return [
    { type: "user_message", app: "phone", text: "fix it" },
    ...edit("e1", join(dir, "src/a.ts"), "one\ntwo\n", "one\n2\n"),
    ...edit("e2", join(dir, "src/a.ts"), "one\n2\n", "one\n2\nthree\n"),
    ...edit("e3", join(dir, "b.md"), undefined, "new\n"),
    { type: "turn_ended", stopReason: "end_turn" },
  ];
}

test("a turn that changed files ends with them listed, each with its counts and a Revert", () => {
  const v = new SessionView("s", () => undefined, silentLogger);
  for (const [i, event] of turn("/w").entries())
    v.apply({ session: "s", seq: i + 1, ts: 0, event });
  const card = v.snapshot().items.find((i) => i.ref === "f8");
  expect(card?.label).toBe("changed 2 files +3 −1");
  const json = JSON.stringify(card?.component);
  expect(json).toContain("src/a.ts");
  expect(json).toContain("new · +1");
  expect(json).toContain('"action":"neo.revert","args":{"turn":8,"path":"/w/src/a.ts"}');
});

test("a turn without edits has no card", () => {
  const v = new SessionView("s", () => undefined, silentLogger);
  const events: SessionEvent[] = [
    { type: "user_message", app: "phone", text: "hi" },
    { type: "turn_ended", stopReason: "end_turn" },
  ];
  for (const [i, event] of events.entries()) v.apply({ session: "s", seq: i + 1, ts: 0, event });
  expect(v.snapshot().items.some((i) => i.ref.startsWith("f"))).toBe(false);
});

test("Revert puts one file back as it was before the turn and tells the agent", async () => {
  const dir = mkdtempSync(join(tmpdir(), "turn-files-"));
  writeFileSync(join(dir, "a.ts"), "one\n2\nthree\n");
  const store = new SessionStore(":memory:");
  store.createSession({ id: "s", cwd: dir });
  const events: SessionEvent[] = [
    { type: "user_message", app: "phone", text: "fix it" },
    ...edit("e1", join(dir, "a.ts"), "one\ntwo\n", "one\n2\n"),
    ...edit("e2", join(dir, "a.ts"), "one\n2\n", "one\n2\nthree\n"),
    { type: "turn_ended", stopReason: "end_turn" },
  ];
  for (const event of events) store.append("s", event);
  const review = new Review({
    store,
    asker: {} as never,
    approvals: () => "ask",
    fileChanged: () => {},
    prompt: () => {},
    log: silentLogger,
  });
  expect(await review.revertTurnFile("s", 6, join(dir, "a.ts"))).toBe(true);
  expect(readFileSync(join(dir, "a.ts"), "utf8")).toBe("one\ntwo\n");
  expect(store.read("s").at(-1)?.event).toMatchObject({ type: "edits_reverted" });
  expect(await review.revertTurnFile("s", 6, join(dir, "other.ts"))).toBe(false);
});

test("Revert undoes a snippet edit (Claude Code's Edit logs only what it replaced)", async () => {
  const dir = mkdtempSync(join(tmpdir(), "turn-files-"));
  const file = join(dir, "a.ts");
  writeFileSync(file, "a\nB\nc\n");
  const store = new SessionStore(":memory:");
  store.createSession({ id: "s", cwd: dir });
  const events: SessionEvent[] = [
    { type: "user_message", app: "phone", text: "capitalise b" },
    ...edit("e1", file, "b", "B"),
    { type: "turn_ended", stopReason: "end_turn" },
  ];
  for (const event of events) store.append("s", event);
  const review = new Review({
    store,
    asker: {} as never,
    approvals: () => "ask",
    fileChanged: () => {},
    prompt: () => {},
    log: silentLogger,
  });
  expect(await review.revertTurnFile("s", 4, file)).toBe(true);
  expect(readFileSync(file, "utf8")).toBe("a\nb\nc\n");
});
