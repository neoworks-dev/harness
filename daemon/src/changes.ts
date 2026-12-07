// What a session changed (session.changes, session.change): the files its completed tool calls
// edited (see edits.ts). The whole session counts, a /clear or a compaction in between doesn't
// start it over: the files are still changed.
import type { DiffLine, SessionChange, SessionEventRecord } from "@neoworks-dev/neo-protocol/types";
import { countOf, editsOf, undo } from "./edits.ts";
import { diffLines } from "./view/diff.ts";

/**
 * The files the session changed, the one changed last first, each with the lines its edits added
 * and removed (every edit counted on its own). A file it created and deleted again isn't listed.
 */
export function changesOf(records: SessionEventRecord[]): SessionChange[] {
  const files = [...editsOf(records).values()]
    .filter((f) => !(f.created && f.deleted))
    .toSorted((a, b) => b.last - a.last);
  return files.map((file) => {
    const change: SessionChange = { path: file.path, ...countOf(file.diffs) };
    if (file.created) change.created = true;
    if (file.deleted) change.deleted = true;
    return change;
  });
}

/**
 * The file `path` as one diff from before the session's first edit to now (`current`: its text
 * on disk, undefined when it is gone), every line of it, the changes marked. When the edits can't
 * be undone on it (it changed since), each edit's own hunks instead. Undefined when the session
 * didn't change that file.
 */
export function changeOf(
  records: SessionEventRecord[],
  path: string,
  current: string | undefined,
): DiffLine[] | undefined {
  const file = editsOf(records).get(path);
  if (!file) return undefined;
  const undone = undo(current, file.diffs);
  if (undone !== undefined) return diffLines(undone.before, current ?? "", "whole");
  return file.diffs.flatMap((d) => diffLines(d.oldText ?? undefined, d.newText));
}
