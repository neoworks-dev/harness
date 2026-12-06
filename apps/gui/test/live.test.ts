import { expect, test } from "bun:test";
import { fitOf, KEYS, nextFrame, toPage, typed } from "../ui/plugins/live/live.ts";

const frame = { app: "kit", stream: "t1", session: "s1", data: "AA==", width: 800, height: 600 };

test("a frame shows for the session shown only, and its end takes it away", () => {
  const shown = nextFrame(undefined, { topic: "live.frame", payload: frame }, "s1");
  expect(shown).toBe(frame);
  expect(nextFrame(undefined, { topic: "live.frame", payload: frame }, "s2")).toBeUndefined();
  expect(
    nextFrame(
      shown,
      { topic: "live.end", payload: { app: "kit", stream: "other", session: "s1" } },
      "s1",
    ),
  ).toBe(frame);
  expect(
    nextFrame(
      shown,
      { topic: "live.end", payload: { app: "kit", stream: "t1", session: "s1" } },
      "s1",
    ),
  ).toBeUndefined();
});

test("a pointer lands on the page point under it", () => {
  // 800×600 into 400×400: half size, 50 px bars above and below.
  const fit = fitOf(400, 400, 800, 600);
  expect(fit).toEqual({ scale: 0.5, left: 0, top: 50 });
  expect(toPage(fit, 100, 100, 800, 600)).toEqual({ x: 200, y: 100 });
  expect(toPage(fit, 100, 20, 800, 600)).toBeUndefined();
});

test("typing sends backspaces for what went and text for what came", () => {
  const events = typed("hello", "help");
  expect(events.filter((e) => e.type === "key" && e.key === KEYS.Backspace)).toHaveLength(4);
  expect(events.at(-1)).toEqual({ type: "text", text: "p" });
  expect(typed("same", "same")).toEqual([]);
});
