// What the daemon tells every client without being asked, kept as values you can read and watch.
import type {
  AgentFocus,
  ConnectorInfo,
  Envelope,
  FileChanged,
  LiveControl,
  LiveEndMessage,
  LiveFrameMessage,
  LiveInput,
  SecretRequest,
  SessionInfo,
  Theme,
} from "@neoworks-dev/neo-protocol/types";
import { Callbacks, WatchedValue } from "./watched.ts";

export class Broadcasts {
  readonly focus: WatchedValue<AgentFocus | undefined>;
  readonly theme: WatchedValue<Theme | undefined>;
  readonly connectors: WatchedValue<ConnectorInfo[]>;
  readonly sessions: WatchedValue<SessionInfo[]>;
  readonly fileChanges: Callbacks<FileChanged>;
  readonly secretRequests: Callbacks<SecretRequest>;
  /** live.frame and live.end, for a client watching a session. */
  readonly live: Callbacks<LiveFrameMessage | LiveEndMessage>;
  /** live.control and live.input, for the app whose stream it is. */
  readonly liveControl: Callbacks<LiveControl>;
  readonly liveInput: Callbacks<LiveInput>;

  constructor(onError: (error: Error) => void) {
    this.focus = new WatchedValue<AgentFocus | undefined>("agent focus", undefined, onError);
    this.theme = new WatchedValue<Theme | undefined>("theme", undefined, onError);
    this.connectors = new WatchedValue<ConnectorInfo[]>("connectors", [], onError);
    this.sessions = new WatchedValue<SessionInfo[]>("sessions", [], onError);
    this.fileChanges = new Callbacks<FileChanged>(onError);
    this.secretRequests = new Callbacks<SecretRequest>(onError);
    this.live = new Callbacks<LiveFrameMessage | LiveEndMessage>(onError);
    this.liveControl = new Callbacks<LiveControl>(onError);
    this.liveInput = new Callbacks<LiveInput>(onError);
  }

  /**
   * Takes in a frame from the daemon. Replies to `connectors.list` and `session.list` count as
   * well: they arrive in order with the broadcasts, so the latest one is always the truth.
   */
  take(frame: Envelope): void {
    switch (frame.topic) {
      case "agent.focus":
        this.focus.set(frame.payload);
        return;
      case "theme":
        this.theme.set(frame.payload);
        return;
      case "connectors.changed":
      case "connectors.list_result":
        this.connectors.set(frame.payload.connectors);
        return;
      case "session.list_result":
        this.sessions.set(frame.payload.sessions);
        return;
      case "session.changed":
      case "session.info":
        this.sessions.set(withSession(this.sessions.value, frame.payload));
        return;
      case "session.removed":
        this.sessions.set(withoutSession(this.sessions.value, frame.payload.id));
        return;
      case "file.changed":
        this.fileChanges.callAll(frame.payload);
        return;
      case "secret.request":
        this.secretRequests.callAll(frame.payload);
        return;
      case "live.frame":
      case "live.end":
        this.live.callAll(frame);
        return;
      case "live.control":
        this.liveControl.callAll(frame.payload);
        return;
      case "live.input":
        this.liveInput.callAll(frame.payload);
        return;
      default:
    }
  }
}

/** The list with `session` replacing the entry of the same id, or added at the end. */
function withSession(sessions: SessionInfo[], session: SessionInfo): SessionInfo[] {
  if (!sessions.some((known) => known.id === session.id)) return [...sessions, session];
  return sessions.map((known) => (known.id === session.id ? session : known));
}

/** The list without the session of that id. */
function withoutSession(sessions: SessionInfo[], id: string): SessionInfo[] {
  return sessions.filter((known) => known.id !== id);
}
