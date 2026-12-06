// What is live for the shown session (Kit's tab while the agent drives it), and whether it is open
// large. Frames come ten a second while the page changes: only the views that draw them read it.
import type { LiveEvent, LiveFrame } from "@neoworks-dev/neo-protocol/types";
import type { DaemonService } from "../../kernel/services/daemon.ts";
import { nextFrame } from "./live.ts";

class LiveView {
  /** The latest frame for the shown session, undefined when nothing is live. */
  frame = $state.raw<LiveFrame>();
  /** Shown over the window, large, with Take over. */
  open = $state(false);

  private daemon?: DaemonService;

  /** Follows the live streams until the returned call stops it. */
  start(daemon: DaemonService): () => void {
    this.daemon = daemon;
    const stop = daemon.onLive((message) => {
      this.frame = nextFrame(this.frame, message, daemon.sessionId);
      if (this.frame === undefined) this.open = false;
    });
    const stopWatching = $effect.root(() => {
      $effect(() => {
        // Another session shown, or the connection gone: what was live isn't this window's now.
        void daemon.sessionId;
        if (daemon.connection !== "open" || this.frame?.session !== daemon.sessionId) this.clear();
      });
    });
    return () => {
      stop();
      stopWatching();
      this.clear();
      this.daemon = undefined;
    };
  }

  /** The user takes the tab over, or hands it back. */
  control(take: boolean): void {
    const frame = this.frame;
    if (frame) void this.daemon?.liveControl(frame.app, frame.stream, take);
  }

  input(events: LiveEvent[]): void {
    const frame = this.frame;
    if (frame && events.length > 0) this.daemon?.liveInput(frame.app, frame.stream, events);
  }

  /** Closes the large view; the agent gets the tab back if the user held it. */
  close(): void {
    if (this.frame?.controlled === true) this.control(false);
    this.open = false;
  }

  private clear(): void {
    this.frame = undefined;
    this.open = false;
  }
}

export const live = new LiveView();
