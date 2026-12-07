// What a session changed (session.changes, session.change): its log read for the diffs of the
// tool calls that completed, folded per file into the file as the session first saw it and as it
// left it. The whole session counts, a /clear or a compaction in between doesn't start it over:
// the files are still changed.
import type {
  DiffContent,
  DiffLine,
  SessionChange,
  SessionEventRecord,
  ToolKind,
} from "@neoworks-dev/neo-protocol/types";
import { diffLines } from "./view/diff.ts";

interface Call {
  kind: ToolKind;
  completed: boolean;
  /** The seq of the update that completed it: the order the edits landed in. */
  done: number;
  /** The diffs of its latest content (a later update's content replaces an earlier one's). */
  diffs: DiffContent[];
}

/** One file over the session: what it was at the first edit, what it is after the last. */
interface Fold {
  before?: string;
  after: string;
  deleted: boolean;
  /** The seq the last edit landed at. */
  last: number;
}

function fold(records: SessionEventRecord[]): Map<string, Fold> {
  const calls = new Map<string, Call>();
  for (const { seq, event } of records) {
    if (event.type === "tool_call") {
      calls.set(event.toolCallId, {
        kind: event.kind,
        completed: event.status === "completed",
        done: seq,
        diffs: [],
      });
    } else if (event.type === "tool_call_update") {
      const call = calls.get(event.toolCallId);
      if (!call) continue;
      if (event.status !== undefined) {
        const completed = event.status === "completed";
        if (completed && !call.completed) call.done = seq;
        call.completed = completed;
      }
      if (event.content !== undefined) {
        call.diffs = event.content.filter((c): c is DiffContent => c.type === "diff");
      }
    }
  }
  const files = new Map<string, Fold>();
  const done = [...calls.values()].filter((c) => c.completed && c.diffs.length > 0);
  for (const call of done.toSorted((a, b) => a.done - b.done)) {
    for (const diff of call.diffs) {
      const known = files.get(diff.path);
      const deleted = call.kind === "delete";
      // A deleted file has nothing left, whatever text the call carries.
      let after = diff.newText;
      if (deleted) after = "";
      if (known) {
        known.after = after;
        known.deleted = deleted;
        known.last = call.done;
      } else {
        files.set(diff.path, { before: diff.oldText, after, deleted, last: call.done });
      }
    }
  }
  return files;
}

/**
 * The files the session changed, the one changed last first: for each, the lines its edits added
 * and removed between the first version the session saw and the last. A file that ended as it
 * began (an edit put back, a created file deleted again) isn't listed.
 */
export function changesOf(records: SessionEventRecord[]): SessionChange[] {
  const changes: { change: SessionChange; order: number }[] = [];
  for (const [path, file] of fold(records)) {
    if (file.deleted && file.before === undefined) continue;
    if (!file.deleted && file.before === file.after) continue;
    let added = 0;
    let removed = 0;
    for (const line of diffLines(file.before, file.after, 0)) {
      if (line.kind === "add") added++;
      else if (line.kind === "remove") removed++;
    }
    const change: SessionChange = { path, added, removed };
    if (file.before === undefined) change.created = true;
    if (file.deleted) change.deleted = true;
    changes.push({ change, order: file.last });
  }
  return changes.toSorted((a, b) => b.order - a.order).map((c) => c.change);
}

/**
 * The file `path` as one diff from the session's first version to its last, every line of it,
 * the changes marked. Undefined when the session didn't change that file.
 */
export function changeOf(records: SessionEventRecord[], path: string): DiffLine[] | undefined {
  const file = fold(records).get(path);
  if (!file) return undefined;
  return diffLines(file.before, file.after, "whole");
}
