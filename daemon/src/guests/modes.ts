// A guest's permission mode is neo's, not the user's: the approvals mode (/approvals) is the one
// setting for what asks, on every harness. So each known adapter runs in the mode that sends its
// questions to the daemon (session/request_permission), where approvals, the sensitive-file guard
// and review mode decide; a mode that answers them inside the adapter (Claude Code's acceptEdits,
// auto, bypassPermissions, dontAsk; Codex's auto review and full access) would get past all three.
// /mode keeps only what isn't about permissions: Claude Code's plan mode. An adapter we don't know
// keeps its modes as they are.
import type { ConfigOption } from "@neoworks-dev/neo-protocol/types";
import type { GuestConfig } from "./guests.ts";

type Adapter = NonNullable<GuestConfig["adapter"]>;

interface Modes {
  /** The mode it runs in: every edit and command it would make asks the daemon first. */
  locked: string;
  /** The others the user may pick with /mode. */
  choosable: readonly string[];
}

const MODES: Record<Adapter, Modes> = {
  claude: { locked: "default", choosable: ["plan"] },
  // read-only is Codex's only preset that asks before an edit or a command that writes;
  // its sandbox runs the rest, which only read.
  codex: { locked: "read-only", choosable: [] },
};

/** The mode the adapter is held in; undefined for an adapter whose modes are its own. */
export function lockedMode(adapter: Adapter | undefined): string | undefined {
  return adapter === undefined ? undefined : MODES[adapter].locked;
}

/** Whether the adapter may run in this mode (the locked one, or one the user may pick). */
export function allowedMode(adapter: Adapter | undefined, value: string): boolean {
  if (adapter === undefined) return true;
  const modes = MODES[adapter];
  return value === modes.locked || modes.choosable.includes(value);
}

/**
 * The options as the user sees them (/mode, session.settings): the mode option with only the
 * allowed modes, or none when there is nothing to choose between.
 */
export function shownOptions(
  adapter: Adapter | undefined,
  options: readonly ConfigOption[],
): ConfigOption[] {
  const out: ConfigOption[] = [];
  for (const option of options) {
    if (option.category !== "mode" || adapter === undefined) {
      out.push(option);
      continue;
    }
    const values = option.values.filter((v) => allowedMode(adapter, v.value));
    if (values.length < 2) continue;
    out.push({ ...option, values });
  }
  return out;
}
