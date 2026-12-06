// What an app shows live while the agent drives it (Kit's tab; live.* on the bus), for the user
// only: the agent never hears of it. Small at the chat's top right while it runs, large over the
// window when pressed, where Take over gives the user the tab until Hand back.
import type { Context } from "@neoworks/extension-system";
import "../shell/slots.ts";
import LiveFull from "./LiveFull.svelte";
import LivePip from "./LivePip.svelte";
import { live } from "./state.svelte.ts";

export const livePane = {
  name: "live",
  inject: ["slots", "daemon", "keyboard"],
  apply(ctx: Context) {
    const { slots, daemon, keyboard } = ctx;
    ctx.effect(() => live.start(daemon), "live view");
    slots.inject("shell.card", (slot) => {
      slot.add({ component: LivePip, order: 0 });
    });
    slots.inject("shell.overlay", (slot) => {
      slot.add({ component: LiveFull });
    });
    // Open large, the window's keys are the page's (and the typing field's).
    keyboard.claim(() => live.open);
  },
};
