// The logic of watching an app live (Kit's tab while the agent drives it), apart from the window:
// which frame is shown, where a pointer lands in the page, and what typing sends. Pure, so tests
// reach it (see the README on runes).
import type {
  LiveEndMessage,
  LiveEvent,
  LiveFrame,
  LiveFrameMessage,
} from "@neoworks-dev/neo-protocol/types";

/** The frame shown after a live message, for the session the window shows. */
export function nextFrame(
  shown: LiveFrame | undefined,
  message: LiveFrameMessage | LiveEndMessage,
  session: string | undefined,
): LiveFrame | undefined {
  if (message.payload.session !== session) return shown;
  if (message.topic === "live.frame") return message.payload;
  // Ended: only the stream shown goes.
  return shown?.stream === message.payload.stream ? undefined : shown;
}

/** How a frame of `frame` CSS pixels sits fitted ("contain") in a box: scale and offset. */
export interface Fit {
  scale: number;
  left: number;
  top: number;
}

export function fitOf(boxW: number, boxH: number, frameW: number, frameH: number): Fit {
  const scale = Math.min(boxW / frameW, boxH / frameH);
  return { scale, left: (boxW - frameW * scale) / 2, top: (boxH - frameH * scale) / 2 };
}

/** The page point under `x`,`y` in the box, or undefined outside the picture. */
export function toPage(
  fit: Fit,
  x: number,
  y: number,
  frameW: number,
  frameH: number,
): { x: number; y: number } | undefined {
  const px = (x - fit.left) / fit.scale;
  const py = (y - fit.top) / fit.scale;
  if (px < 0 || py < 0 || px > frameW || py > frameH) return undefined;
  return { x: px, y: py };
}

/** WebDriver's names for the keys the window passes on as keys, not as typed text. */
export const KEYS: Record<string, string> = {
  Enter: "",
  Tab: "",
  Escape: "",
  Backspace: "",
  Delete: "",
  ArrowLeft: "",
  ArrowUp: "",
  ArrowRight: "",
  ArrowDown: "",
  Home: "",
  End: "",
  PageUp: "",
  PageDown: "",
};

/** A key pressed and released. */
export function press(key: string): LiveEvent[] {
  return [
    { type: "key", action: "down", key },
    { type: "key", action: "up", key },
  ];
}

/** What changed from `before` to `after` in the typing field: backspaces, then the new text. */
export function typed(before: string, after: string): LiveEvent[] {
  let common = 0;
  while (common < before.length && common < after.length && before[common] === after[common])
    common++;
  const events: LiveEvent[] = [];
  const backspace = KEYS.Backspace ?? "";
  for (let i = common; i < before.length; i++) events.push(...press(backspace));
  const added = after.slice(common);
  if (added !== "") events.push({ type: "text", text: added });
  return events;
}
