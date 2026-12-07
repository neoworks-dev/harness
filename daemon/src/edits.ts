// What the agents' edits did to files, from the diffs their tool calls logged. A diff is not
// always a whole file: Claude Code's Edit logs only the replaced snippet (old_string →
// new_string), a Write the whole file. So line counts add up each edit's own, and the file as it
// was before is found by undoing the edits on the file as it is now, newest first: a whole-file
// diff puts its old text back, a snippet's new text is replaced by its old text where it stands.
import type { DiffContent, SessionEventRecord, ToolKind } from "@neoworks-dev/neo-protocol/types";
import { diffLines } from "./view/diff.ts";

/** A file's edits over some stretch of the log, oldest first. */
export interface FileEdits {
  path: string;
  diffs: DiffContent[];
  /** The first edit made it (its diff had no old text). */
  created: boolean;
  /** The last edit was a delete. */
  deleted: boolean;
  /** The seq the last edit landed at. */
  last: number;
}

interface Call {
  kind: ToolKind;
  completed: boolean;
  done: number;
  diffs: DiffContent[];
}

/** The files the completed calls between `from` and `to` (seqs, inclusive) edited, by path. */
export function editsOf(
  records: SessionEventRecord[],
  from = 0,
  to = Number.POSITIVE_INFINITY,
): Map<string, FileEdits> {
  const calls = new Map<string, Call>();
  for (const { seq, event } of records) {
    if (seq < from || seq > to) continue;
    if (event.type === "tool_call") {
      const completed = event.status === "completed";
      calls.set(event.toolCallId, { kind: event.kind, completed, done: seq, diffs: [] });
    } else if (event.type === "tool_call_update") {
      const call = calls.get(event.toolCallId);
      if (!call) continue;
      if (event.status !== undefined) {
        const completed = event.status === "completed";
        if (completed && !call.completed) call.done = seq;
        call.completed = completed;
      }
      // A later update's content replaces an earlier one's.
      if (event.content !== undefined) {
        call.diffs = event.content.filter((c): c is DiffContent => c.type === "diff");
      }
    }
  }
  const files = new Map<string, FileEdits>();
  const done = [...calls.values()].filter((c) => c.completed && c.diffs.length > 0);
  for (const call of done.toSorted((a, b) => a.done - b.done)) {
    for (const diff of call.diffs) {
      const known = files.get(diff.path);
      const deleted = call.kind === "delete";
      if (known) {
        known.diffs.push(diff);
        known.deleted = deleted;
        known.last = call.done;
      } else {
        const created = diff.oldText === undefined || diff.oldText === null;
        files.set(diff.path, { path: diff.path, diffs: [diff], created, deleted, last: call.done });
      }
    }
  }
  return files;
}

/** The lines the edits added and removed, each edit counted on its own. */
export function countOf(diffs: DiffContent[]): { added: number; removed: number } {
  let added = 0;
  let removed = 0;
  for (const diff of diffs) {
    for (const line of diffLines(diff.oldText ?? undefined, diff.newText, 0)) {
      if (line.kind === "add") added++;
      else if (line.kind === "remove") removed++;
    }
  }
  return { added, removed };
}

const BOM = "﻿";

/** Editors keep a BOM and CRLF out of the diffs: compare without them. */
function plain(text: string): string {
  return (text.startsWith(BOM) ? text.slice(1) : text).replaceAll("\r\n", "\n");
}

/** How often `part` stands in `text`, stopping at two. */
function occurrences(text: string, part: string): number {
  const first = text.indexOf(part);
  if (first < 0) return 0;
  return text.indexOf(part, first + 1) < 0 ? 1 : 2;
}

/**
 * The file before `diffs`, from what it is now (`current`, undefined when it doesn't exist):
 * `{ before }`, before undefined when the edits created it; undefined when an edit can't be
 * found in the file any more (it changed since, or a snippet stands twice).
 */
export function undo(
  current: string | undefined,
  diffs: DiffContent[],
): { before: string | undefined } | undefined {
  let text = current === undefined ? undefined : plain(current);
  for (const diff of diffs.toReversed()) {
    const oldText = diff.oldText ?? undefined;
    const newText = plain(diff.newText);
    if (text === undefined) {
      // Deleted after this edit: only a whole-file diff says what it held.
      if (oldText === undefined) return undefined;
      text = newText;
    }
    if (oldText === undefined) {
      // It made the file: before it there was none.
      if (text !== newText) return undefined;
      text = undefined;
      continue;
    }
    const old = plain(oldText);
    if (text === newText) {
      text = old;
    } else if (newText !== "" && occurrences(text, newText) === 1) {
      text = text.replace(newText, () => old);
    } else {
      return undefined;
    }
  }
  return { before: text };
}

/** `text` with the line endings and BOM of `like` (the file as it is on disk). */
export function inStyleOf(text: string, like: string | undefined): string {
  if (like === undefined) return text;
  let out = text;
  if (like.includes("\r\n")) out = out.replaceAll("\n", "\r\n");
  if (like.startsWith(BOM)) out = BOM + out;
  return out;
}
