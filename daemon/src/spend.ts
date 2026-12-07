// What the agents cost (spend.get): the usage events the sessions log with a cost, summed per day,
// per project (the session's working directory) and per harness. Nothing is stored for it; each
// request reads the cost events of the sessions again (see SessionStore.costEvents).
import type { SpendResult } from "@neoworks-dev/neo-protocol/types";
import type { CostEvent, SessionStore } from "./store.ts";

const MINUTE_MS = 60_000;
const DAY_MS = 86_400_000;

export interface SpendOptions {
  /** How many days back, today included. */
  days: number;
  /** Where the client's days begin: its offset from UTC in minutes, east positive. */
  utcOffset: number;
  /** Unix ms; the end of the window is the day this is in. */
  now: number;
  /** The harness a session has before it chose one (Settings.main). */
  main: string;
}

/** The day `ts` is in, counted from 1970-01-01, for a client at `utcOffset`. */
function dayOf(ts: number, utcOffset: number): number {
  return Math.floor((ts + utcOffset * MINUTE_MS) / DAY_MS);
}

/** YYYY-MM-DD of a day counted from 1970-01-01. */
function dayName(day: number): string {
  return new Date(day * DAY_MS).toISOString().slice(0, 10);
}

/** What a session spent, as (when, harness, amount) pieces. */
export interface Spent {
  ts: number;
  harness: string;
  cost: number;
}

/**
 * What a session's log says it spent, each piece when it was spent.
 *
 * A usage event's `cost` is not what the last request cost: it is the agent's total for the
 * session so far (cumulative; see Usage in the protocol), and every event repeats it. Summing the
 * events would count each request again and again, and keeping only the last value per session
 * would put everything on the day of the last event, however long the session ran. So the amount
 * spent is the step from the agent's previous number to this one, on the day of this event: a
 * session that runs over midnight splits its cost over both days, and the days add up to the
 * total.
 *
 * Each agent in a session counts apart (neo's own, and the guests: Claude Code, Codex…), so one's
 * number never reads as a fall of the other's. A number lower than the one before means the
 * agent's count started over (a new agent session after a harness switch, a compaction): then the
 * new number is all spent since, not a negative step.
 *
 * The harness is the event's `agent` (a guest's numbers), else the session's harness at the time,
 * from its /harness choices.
 */
export function spentIn(events: CostEvent[], main: string): Spent[] {
  const spent: Spent[] = [];
  const last = new Map<string, number>();
  let harness = main;
  for (const event of events) {
    if (event.kind === "harness") {
      harness = event.harness;
      continue;
    }
    const agent = event.agent ?? harness;
    const before = last.get(agent) ?? 0;
    last.set(agent, event.cost);
    const step = event.cost >= before ? event.cost - before : event.cost;
    if (step > 0) spent.push({ ts: event.ts, harness: agent, cost: step });
  }
  return spent;
}

/** What was spent in the window, from the cost events of each session. */
export function spendOf(
  sessions: { cwd: string; events: CostEvent[] }[],
  options: SpendOptions,
): SpendResult {
  const { days, utcOffset, now, main } = options;
  const today = dayOf(now, utcOffset);
  const first = today - days + 1;
  const perDay = new Array<number>(days).fill(0);
  const perProject = new Map<string, { cost: number; sessions: number }>();
  const perHarness = new Map<string, number>();
  let total = 0;
  for (const { cwd, events } of sessions) {
    let counted = false;
    for (const { ts, harness, cost } of spentIn(events, main)) {
      const day = dayOf(ts, utcOffset);
      if (day < first || day > today) continue;
      perDay[day - first] = (perDay[day - first] ?? 0) + cost;
      total += cost;
      perHarness.set(harness, (perHarness.get(harness) ?? 0) + cost);
      // A session that moved to another directory counts there with all it spent.
      const project = perProject.get(cwd) ?? { cost: 0, sessions: 0 };
      project.cost += cost;
      if (!counted) project.sessions += 1;
      counted = true;
      perProject.set(cwd, project);
    }
  }
  return {
    total,
    days: perDay.map((cost, i) => ({ day: dayName(first + i), cost })),
    projects: [...perProject]
      .map(([cwd, { cost, sessions }]) => ({ cwd, cost, sessions }))
      .sort((a, b) => b.cost - a.cost),
    harnesses: [...perHarness]
      .map(([harness, cost]) => ({ harness, cost }))
      .sort((a, b) => b.cost - a.cost),
  };
}

/**
 * What every session in the store spent in a window. Reading the cost events of every session
 * takes a while on a big log (about a second for 260 sessions), so a session's are kept until
 * something is appended to it: only the sessions in use are read again.
 */
export class Spend {
  private readonly cache = new Map<string, { seq: number; events: CostEvent[] }>();

  constructor(private readonly store: SessionStore) {}

  of(options: SpendOptions): SpendResult {
    const rows = this.store.listSessions();
    const known = new Set(rows.map((row) => row.id));
    for (const id of this.cache.keys()) if (!known.has(id)) this.cache.delete(id);
    const sessions = rows.map(({ id, cwd, lastSeq }) => {
      let kept = this.cache.get(id);
      if (kept?.seq !== lastSeq) {
        kept = { seq: lastSeq, events: this.store.costEvents(id) };
        this.cache.set(id, kept);
      }
      return { cwd, events: kept.events };
    });
    return spendOf(sessions, options);
  }
}
