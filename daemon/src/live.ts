// What an app shows while the agent drives it (Kit's tab), live for the user (live.* on the bus).
// The app sends frames; they belong to the session whose call to the app runs or ran last, and go
// to the clients following that session. The user's control and input go back to the connection
// that registered the app. None of it is part of a session's log: the agent never sees it.
import type { LiveControl, LiveEnd, LiveFrame, LiveInput } from "@neoworks-dev/neo-protocol/types";

/** A stream the relay knows: who sends it, whose session it shows, its latest frame. */
interface Stream<Owner> {
  owner: Owner;
  session: string | undefined;
  last: LiveFrame;
}

function streamKey(app: string, stream: string): string {
  return `${app}\u0000${stream}`;
}

export class LiveRelay<Owner> {
  /** The session that called each app last. */
  private readonly callers = new Map<string, string>();
  private readonly streams = new Map<string, Stream<Owner>>();

  /** An agent in `session` calls `app`: what the app shows from now on is that session's. */
  called(app: string, session: string | undefined): void {
    if (session !== undefined) this.callers.set(app, session);
  }

  /**
   * A frame from `owner`: `sent` with the session it belongs to set (undefined when no session
   * has called the app yet: nobody to show it to), and `moved` when another session called the
   * app since, the end to tell the one it showed in before.
   */
  frame(owner: Owner, frame: LiveFrame): { sent?: LiveFrame; moved?: LiveEnd } {
    const key = streamKey(frame.app, frame.stream);
    const known = this.streams.get(key);
    const session = this.callers.get(frame.app);
    if (session === undefined) return {};
    const sent: LiveFrame = { ...frame, session };
    this.streams.set(key, { owner, session, last: sent });
    const moved =
      known?.session !== undefined && known.session !== session
        ? { app: frame.app, stream: frame.stream, session: known.session }
        : undefined;
    return { sent, moved };
  }

  /** The stream ended; the end to pass on, or undefined when it was never shown. */
  end(end: LiveEnd): LiveEnd | undefined {
    const key = streamKey(end.app, end.stream);
    const known = this.streams.get(key);
    if (!known) return undefined;
    this.streams.delete(key);
    return known.session === undefined ? undefined : { ...end, session: known.session };
  }

  /** Where a client's control or input goes: the stream's sender; undefined when it isn't live. */
  ownerOf(message: LiveControl | LiveInput): Owner | undefined {
    return this.streams.get(streamKey(message.app, message.stream))?.owner;
  }

  /** The latest frame of each live stream of `session`, for a client that starts following it. */
  current(session: string): LiveFrame[] {
    return [...this.streams.values()].filter((s) => s.session === session).map((s) => s.last);
  }

  /** A connection went away: its streams end. Returns the ends to pass on. */
  disconnect(owner: Owner): LiveEnd[] {
    const ended: LiveEnd[] = [];
    for (const [key, stream] of this.streams) {
      if (stream.owner !== owner) continue;
      this.streams.delete(key);
      if (stream.session !== undefined) {
        ended.push({ app: stream.last.app, stream: stream.last.stream, session: stream.session });
      }
    }
    return ended;
  }
}
