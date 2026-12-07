import { afterEach, expect, test } from "bun:test";
import type { SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { Spend, spentIn } from "../src/spend.ts";
import { type CostEvent, SessionStore } from "../src/store.ts";

const cleanups: (() => void)[] = [];
afterEach(() => {
  for (const cleanup of cleanups.splice(0)) cleanup();
});

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
// 2026-12-10 12:00 UTC.
const NOW = Date.UTC(2026, 11, 10, 12);

const cost = (ts: number, amount: number, agent?: string): CostEvent =>
  agent === undefined
    ? { kind: "cost", ts, cost: amount }
    : { kind: "cost", ts, cost: amount, agent };

function setup(): SessionStore {
  const store = new SessionStore(":memory:");
  cleanups.push(() => store.close());
  return store;
}

const usage = (amount: number, agent?: string): SessionEvent =>
  agent === undefined ? { type: "usage", cost: amount } : { type: "usage", cost: amount, agent };

test("a cumulative cost is counted by its steps, each on the day it was reached", () => {
  // 1.00 after the first day's work, 1.50 and 2.00 the next day: 1.00 + 1.00, not 1.00 + 1.50 + 2.00.
  const spent = spentIn(
    [cost(NOW - DAY, 0.4), cost(NOW - DAY + HOUR, 1), cost(NOW, 1.5), cost(NOW + HOUR, 2)],
    "neo",
  );
  expect(spent.map((s) => s.cost)).toEqual([0.4, 0.6, 0.5, 0.5]);
  expect(spent.reduce((sum, s) => sum + s.cost, 0)).toBeCloseTo(2);
});

test("a number that falls is a count started over, not a negative step", () => {
  const spent = spentIn([cost(NOW, 3), cost(NOW + HOUR, 0.5), cost(NOW + 2 * HOUR, 0.75)], "neo");
  expect(spent.map((s) => s.cost)).toEqual([3, 0.5, 0.25]);
});

test("each agent counts apart, and the harness is the guest or else the session's", () => {
  const spent = spentIn(
    [
      cost(NOW, 1),
      cost(NOW + HOUR, 5, "claude"),
      cost(NOW + 2 * HOUR, 2),
      { kind: "harness", ts: NOW + 3 * HOUR, harness: "codex" },
      cost(NOW + 4 * HOUR, 0.25),
    ],
    "neo",
  );
  expect(spent.map((s) => [s.harness, s.cost])).toEqual([
    ["neo", 1],
    ["claude", 5],
    ["neo", 1],
    ["codex", 0.25],
  ]);
});

test("spend sums days, projects and harnesses over the window from the log", () => {
  const store = setup();
  const a = store.createSession({ id: "a", cwd: "/work/app" }).id;
  const b = store.createSession({ id: "b", cwd: "/work/lib" }).id;
  const c = store.createSession({ id: "c", cwd: "/work/app" }).id;
  store.append(a, usage(1), NOW - 2 * DAY);
  store.append(a, usage(3), NOW - DAY);
  store.append(
    a,
    { type: "setting_changed", harness: "daemon", option: "harness", value: "claude" },
    NOW - DAY,
  );
  store.append(a, usage(4), NOW);
  store.append(a, { type: "usage", contextUsed: 10 }, NOW);
  store.append(b, usage(0.5, "codex"), NOW);
  // Spent before the window starts: its steps are not in it, though its number goes on from there.
  store.append(c, usage(7), NOW - 40 * DAY);
  store.append(c, usage(9), NOW - HOUR);

  const spent = new Spend(store);
  const result = spent.of({ days: 3, utcOffset: 0, now: NOW, main: "neo" });
  expect(result.days.map((d) => d.day)).toEqual(["2026-12-08", "2026-12-09", "2026-12-10"]);
  expect(result.days.map((d) => d.cost)).toEqual([1, 2, 6.5]);
  expect(result.total).toBeCloseTo(9.5);
  expect(result.projects).toEqual([
    { cwd: "/work/app", cost: 9, sessions: 2 },
    { cwd: "/work/lib", cost: 0.5, sessions: 1 },
  ]);
  // Session a's 4 came after it switched to claude, whose own count started at 0.
  expect(result.harnesses).toEqual([
    { harness: "neo", cost: 5 },
    { harness: "claude", cost: 4 },
    { harness: "codex", cost: 0.5 },
  ]);
});

test("a day is the client's, by its offset from UTC", () => {
  const store = setup();
  const s = store.createSession({ id: "a", cwd: "/w" }).id;
  // 23:30 UTC on the 9th is 01:30 on the 10th in UTC+2.
  store.append(s, usage(2), Date.UTC(2026, 11, 9, 23, 30));
  const spent = new Spend(store);
  const utc = spent.of({ days: 2, utcOffset: 0, now: NOW, main: "neo" });
  expect(utc.days).toEqual([
    { day: "2026-12-09", cost: 2 },
    { day: "2026-12-10", cost: 0 },
  ]);
  const east = spent.of({ days: 2, utcOffset: 120, now: NOW, main: "neo" });
  expect(east.days).toEqual([
    { day: "2026-12-09", cost: 0 },
    { day: "2026-12-10", cost: 2 },
  ]);
});

test("what is spent after a request shows in the next one", () => {
  const store = setup();
  const s = store.createSession({ id: "a", cwd: "/w" }).id;
  const spent = new Spend(store);
  const ask = (): number => spent.of({ days: 1, utcOffset: 0, now: NOW, main: "neo" }).total;
  store.append(s, usage(1), NOW);
  expect(ask()).toBe(1);
  store.append(s, usage(1.5), NOW);
  expect(ask()).toBe(1.5);
  store.deleteSession(s);
  expect(ask()).toBe(0);
});
