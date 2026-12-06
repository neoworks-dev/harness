// Old/new text → numbered diff lines with hunk headers, so renderers never diff.
import { structuredPatch } from "diff";
import type { DiffLine } from "@neoworks-dev/neo-protocol/types";

const CONTEXT = 3;

/** `context`: unchanged lines around each change; `whole` shows the whole file, as one hunk. */
export function diffLines(
  oldText: string | undefined,
  newText: string,
  context: number | "whole" = CONTEXT,
): DiffLine[] {
  // A context as long as both files together keeps every line, in one hunk.
  const count = (text: string): number => text.split("\n").length;
  const around = context === "whole" ? count(oldText ?? "") + count(newText) : context;
  const patch = structuredPatch("a", "b", oldText ?? "", newText, "", "", { context: around });
  const lines: DiffLine[] = [];
  for (const hunk of patch.hunks) {
    lines.push({
      kind: "hunk",
      text: `@@ -${hunk.oldStart},${hunk.oldLines} +${hunk.newStart},${hunk.newLines} @@`,
    });
    let oldLine = hunk.oldStart;
    let newLine = hunk.newStart;
    for (const raw of hunk.lines) {
      const text = raw.slice(1);
      if (raw.startsWith("+")) lines.push({ kind: "add", text, new: newLine++ });
      else if (raw.startsWith("-")) lines.push({ kind: "remove", text, old: oldLine++ });
      else if (raw.startsWith(" "))
        lines.push({ kind: "context", text, old: oldLine++, new: newLine++ });
      // "\ No newline at end of file" carries no content.
    }
  }
  return lines;
}
