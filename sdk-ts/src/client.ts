// The client an app holds: requests to the daemon, and the values and subscriptions it keeps
// current. The wire work is in connection.ts, the following of sessions in subscriptions.ts.
import type {
  AgentDefinitionInfo,
  AgentFocus,
  AgentMove,
  AppAskParams,
  AppMessageParams,
  AppPresence,
  Asset,
  AssetPut,
  ConnectorInfo,
  HarnessInfo,
  Envelope,
  FileChanged,
  LiveControl,
  LiveEndMessage,
  LiveEvent,
  LiveFrame,
  LiveFrameMessage,
  LiveInput,
  ScheduledPrompt,
  SecretRequest,
  SessionCreateParams,
  SessionInfo,
  SessionInput,
  SessionSearchHit,
  WaitingInput,
  SessionSettingsPayload,
  SlashCommand,
  SpendResult,
  Theme,
  UiAction,
} from "@neoworks-dev/neo-protocol/types";
import type { AddressSource } from "./address.ts";
import { Broadcasts } from "./broadcasts.ts";
import { Connection, type ConnectionState } from "./connection.ts";
import { reportUnlessDisconnected } from "./errors.ts";
import {
  Subscriptions,
  type SubscribeOptions,
  type ViewSubscribeOptions,
} from "./subscriptions.ts";
import type { Unsubscribe, Watched } from "./watched.ts";

const DEFAULT_REQUEST_TIMEOUT_MS = 10_000;

export interface ConnectOptions {
  /** Your client's name, sent to the daemon in hello, for example `notes`. */
  client: string;
  /**
   * Where the daemon is. Called on every (re)connect, because a restarted daemon has a new port
   * and token. Outside a browser it defaults to the daemon on this machine (`daemonJsonAddress`);
   * `fixedAddress` is for when you were told the address.
   */
  address: AddressSource;
  /** Registered on connect and again after every reconnect. Change it with `setPresence`. */
  presence?: AppPresence;
  /** Reconnect after the connection drops (default true). */
  reconnect?: boolean;
  /**
   * If the daemon isn't running at first, keep trying until it is, instead of rejecting. Lets an
   * app start before the daemon (default false).
   */
  waitForDaemon?: boolean;
  /**
   * How long to wait for the daemon's answer to a request before rejecting with `TimeoutError`
   * (default 10000).
   */
  requestTimeoutMs?: number;
  /**
   * Called with failures nobody is waiting for: a presence the daemon refuses on reconnect, a
   * subscription it refuses, an error thrown by one of your callbacks.
   */
  onError?: (error: Error) => void;
}

export interface InputOptions {
  /** The app the input comes from; defaults to the presence's app, else the client name. */
  app?: string;
  /** Absolute paths of images to attach. */
  images?: string[];
  /** Into the running turn at once, whatever the session's steer setting says (Alt-Enter). */
  steer?: boolean;
}

/**
 * Connects to the daemon, says hello and registers the presence, if any.
 *
 * Rejects with `DisconnectedError` if the daemon cannot be reached (unless `waitForDaemon` is
 * set), and with `NeoError` if it refuses the client or the presence.
 */
export function connect(options: ConnectOptions): Promise<Client> {
  return Client.open(options);
}

/**
 * A connection to neo daemon. Get one from `connect`. It survives a daemon restart:
 * it reconnects, registers the presence again, and resumes every subscription.
 *
 * Requests reject with `NeoError` when the daemon refuses them, with `DisconnectedError` when
 * there is no connection (also for requests still waiting when it drops), and with
 * `TimeoutError` when the daemon does not answer.
 */
export class Client {
  /**
   * Where the connection is: `connecting`, `open`, `reconnecting` after a drop, or `closed` for
   * good. Becomes `open` once a (re)connect is fully set up.
   */
  readonly state: Watched<ConnectionState>;
  /**
   * Where the agent lives: the current session and the app showing the agent (no app: nowhere).
   * Undefined until the daemon's first `agent.focus`, which it sends after every (re)connect and
   * on every change.
   */
  readonly focus: Watched<AgentFocus | undefined>;
  /** The daemon's theme. Undefined until the daemon sends it, which it does after every (re)connect. */
  readonly theme: Watched<Theme | undefined>;
  /** Every connector the daemon knows. Empty until the list arrives after a (re)connect. */
  readonly connectors: Watched<ConnectorInfo[]>;
  /**
   * Every session, kept current as the daemon announces changes (state, title, preview). Empty
   * until the list arrives after a (re)connect. Sessions you create yourself are added at once.
   */
  readonly sessions: Watched<SessionInfo[]>;

  private readonly connection: Connection;
  private readonly broadcasts: Broadcasts;
  private readonly subscriptions: Subscriptions;
  private presence?: AppPresence;

  private constructor(
    private readonly options: ConnectOptions,
    private readonly reportError: (error: Error) => void,
  ) {
    this.presence = options.presence;
    this.broadcasts = new Broadcasts(reportError);
    this.connection = new Connection({
      name: options.client,
      address: options.address,
      reconnect: options.reconnect !== false,
      waitForDaemon: options.waitForDaemon === true,
      replyTimeoutMs: options.requestTimeoutMs ?? DEFAULT_REQUEST_TIMEOUT_MS,
      introduce: () => this.registerPresence(),
      onFrame: (frame) => this.take(frame),
      onError: reportError,
    });
    this.subscriptions = new Subscriptions({ connection: this.connection, onError: reportError });
    this.state = this.connection.state;
    this.focus = this.broadcasts.focus;
    this.theme = this.broadcasts.theme;
    this.connectors = this.broadcasts.connectors;
    this.sessions = this.broadcasts.sessions;
    this.state.on((state) => {
      if (state === "open") this.resumeAfterConnect();
    });
  }

  /** Use `connect`. */
  static async open(options: ConnectOptions): Promise<Client> {
    const reportError = (error: Error): void => options.onError?.(error);
    const client = new Client(options, reportError);
    await client.connection.start();
    return client;
  }

  /**
   * Moves the agent to `move.app` (an open connector of kind app), or home when `app` is omitted.
   * With `move.session`, that session also becomes the current one for everybody. Resolves once
   * the daemon has acted; rejects with `NeoError` `not_found` for an unknown app or session.
   */
  async moveAgent(move: AgentMove = {}): Promise<void> {
    await this.connection.request("agent.move", move);
  }

  /**
   * Sets the presence: sent now (if connected) and again after every reconnect. Send
   * `open: false` to say the app is closing.
   */
  async setPresence(presence: AppPresence): Promise<void> {
    this.presence = presence;
    if (this.isOpen()) await this.registerPresence();
  }

  /**
   * Tells the daemon what the app shows now (the presence `context`, for example the open file)
   * without sending the whole presence again. The agent sees it at its next turn. Cheap enough
   * to call on every cursor move; kept for reconnects. Needs a presence, so it rejects with a
   * plain `Error` if there is none yet.
   */
  async setContext(context: Record<string, string>): Promise<void> {
    if (!this.presence) throw new Error("setContext needs a presence; call setPresence first");
    this.presence = { ...this.presence, context };
    if (!this.isOpen()) return;
    await this.connection.request("app.context", { app: this.presence.app, context });
  }

  /**
   * Asks the user a question (an approval before the app acts) and waits for the answer. The
   * daemon puts it in the session as a permission request, so every client shows it and the
   * phone notifies about it, and any of them can answer. Resolves with the id of the option the
   * user picked, or `undefined` when nobody did: the turn was cancelled, the session removed, or
   * `signal` aborted (the question is then withdrawn). Treat `undefined` as declined. There is no
   * timeout: it takes as long as the user does. Rejects with `DisconnectedError` when the
   * connection drops, since the daemon withdraws the question with it, and with `NeoError`
   * `bad_request` / `not_found` for a question it refuses. Without `question.session` it is asked
   * in the agent's current session; without `question.app`, as the app registered by the presence.
   */
  async ask(
    question: AppAskParams,
    options: { signal?: AbortSignal } = {},
  ): Promise<string | undefined> {
    if (options.signal?.aborted) return undefined;
    const { option } = await this.connection.requestPatiently("app.ask", question, {
      signal: options.signal,
      withdraw: (ask) => ({ topic: "app.ask_cancel", payload: { ask } }),
    });
    return option;
  }

  /**
   * Tells the session's agent something, as a message from this app (`kit` → `main` in the chat),
   * and wakes it when it is idle: Kit, when a support chat it watches gets a reply. The agent
   * reads it at its next tool call while it works, or in a turn of its own. Resolves once the
   * daemon has queued it; messages of this app the agent hasn't read yet fold into one. It is for
   * events, not a conversation: an app and session get 6 messages a minute, and more are refused
   * with `NeoError` `bad_request` (as are an empty or too long text and an agent with 20 unread
   * messages); `not_found` for an unknown session. Without `options.session` it goes to the
   * agent's current session; without `options.app`, as the app registered by the presence.
   */
  async message(text: string, options: { session?: string; app?: string } = {}): Promise<void> {
    const params: AppMessageParams = { text };
    if (options.session !== undefined) params.session = options.session;
    if (options.app !== undefined) params.app = options.app;
    await this.connection.request("app.message", params);
  }

  /** Fetches the sessions from the daemon. Also what `sessions` is filled from. */
  async listSessions(): Promise<SessionInfo[]> {
    const { sessions } = await this.connection.request("session.list");
    return sessions;
  }

  /**
   * The harnesses `session` can switch to, each with what it offers to set (model, effort, mode)
   * and the current values, for a picker. A harness that could not be asked has `options: []`
   * and an `error`. Setting is done by sending `/model [harness] <value>`, `/effort`, `/mode` or
   * `/harness <name>` as the session's input. Asking may start a guest's adapter, so it can take
   * seconds; with `known`, nothing is started and a harness whose options are not known yet has
   * `options: []`.
   */
  sessionSettings(session: string, known?: boolean): Promise<SessionSettingsPayload> {
    return this.connection.request("session.settings", known ? { session, known } : { session });
  }

  /**
   * The session's / menu, in order: the daemon's own commands, one per guest (`/claude <task>`),
   * then the ones the harness it runs on offers (`harness` set). A command with `required` does
   * nothing without arguments, so picking it should complete it rather than send it. The menu
   * changes with the session's harness and what that offers: ask when the menu opens. Picking is
   * sending `/name args` as the session's input.
   */
  async sessionCommands(session: string): Promise<SlashCommand[]> {
    const { commands } = await this.connection.request("session.commands", { session });
    return commands;
  }

  /** Starts a new session (in `params.cwd`, by default the daemon's home directory). */
  createSession(params: SessionCreateParams = {}): Promise<SessionInfo> {
    return this.connection.request("session.create", params);
  }

  /** Fetches the connectors from the daemon. Also what `connectors` is filled from. */
  async listConnectors(): Promise<ConnectorInfo[]> {
    const { connectors } = await this.connection.request("connectors.list");
    return connectors;
  }

  /**
   * The agents a session can run on: neo's own and the guests, whether each is installed and
   * signed in, and what it takes of the context before the first message.
   */
  async listHarnesses(): Promise<HarnessInfo[]> {
    const { harnesses } = await this.connection.request("harnesses.list");
    return harnesses;
  }

  /**
   * The agent definitions a session can run as (`/agent name`, or `createSession({agent})`),
   * with the frontmatter of each as written: the daemon reads `harness`, `model`, `effort` and
   * `approvals`, every other key (an app's own) is only passed on, as a string or a list of
   * strings. For a session's directory (its project's definitions come with the user's and the
   * plugins'), or one a session would start in; none: the daemon's home directory.
   */
  async listAgentDefinitions(
    where: { session?: string; cwd?: string } = {},
  ): Promise<AgentDefinitionInfo[]> {
    const { agents } = await this.connection.request("agents.list", where);
    return agents;
  }

  /**
   * Replays the session's events from `options.fromSeq`, then follows it live. After a
   * reconnect it carries on from the last event delivered, so nothing is missed or repeated.
   * Works while disconnected too: it starts when the connection opens.
   *
   * `onEvent` and `onLive` fire as described in `SubscribeOptions`. If the daemon refuses (an
   * unknown session), the error goes to `options.onError`, else to the client's `onError`.
   * Returns the function that stops it.
   */
  subscribe(session: string, options: SubscribeOptions): Unsubscribe {
    return this.subscriptions.followEvents(session, options);
  }

  /**
   * Follows the resolved view of a session (or, with `options.agent`, of one agent's work in
   * it): `onSnapshot` first, then `onPatch` for each change. After a reconnect the client
   * subscribes again and a fresh snapshot arrives, so replace your state with it. Patches are
   * never delivered before the snapshot they apply to. Works while disconnected too: it starts
   * when the connection opens.
   *
   * If the daemon refuses (an unknown session), the error goes to `options.onError`, else to the
   * client's `onError`. Returns the function that stops it.
   */
  subscribeView(session: string, options: ViewSubscribeOptions): Unsubscribe {
    return this.subscriptions.followView(session, options);
  }

  /**
   * Reports that a button was pressed in the view item `ref`. `copy:` actions are the
   * renderer's to handle and never reach the daemon.
   */
  async action(session: string, ref: string, action: string, args?: unknown): Promise<void> {
    const payload: UiAction = { session, ref, action };
    if (args !== undefined) payload.args = args;
    await this.connection.request("ui.action", payload);
  }

  /**
   * Sends text (and images) to the session's agent as user input. Resolves once the daemon has
   * queued it, not when the agent has answered; follow the answer with `subscribe`.
   */
  async input(session: string, text: string, options: InputOptions = {}): Promise<void> {
    const payload: SessionInput = { session, app: options.app ?? this.defaultApp(), text };
    if (options.images && options.images.length > 0) payload.images = options.images;
    if (options.steer) payload.steer = true;
    await this.connection.request("session.input", payload);
  }

  /** Cancels the turn that is running in the session. Inputs queued behind it still run. */
  async cancel(session: string): Promise<void> {
    await this.connection.request("session.cancel", { session });
  }

  /**
   * Takes back the inputs this app queued behind the running turn, oldest first, to edit them.
   * Those a running neo turn already took in are not among them.
   */
  async unqueue(session: string, app = this.defaultApp()): Promise<WaitingInput[]> {
    const { inputs } = await this.connection.request("session.unqueue", { session, app });
    return inputs;
  }

  /**
   * Stores a file (`asset.path`, copied in) or bytes (`asset.data`, base64) in the daemon's
   * asset store and returns the asset. Its `handle` (`asset://…`) can be given to other apps and
   * tools. Identical content gets the same handle.
   */
  putAsset(asset: AssetPut): Promise<Asset> {
    return this.connection.request("asset.put", asset);
  }

  /** Looks up an asset by handle. Rejects with `NeoError` `not_found` for an unknown one. */
  getAsset(handle: string): Promise<Asset> {
    return this.connection.request("asset.get", { handle });
  }

  /**
   * Has the daemon download the image at an `http(s)://` URL into its asset store, once per URL,
   * and returns the asset. Rejects with `NeoError` `bad_request` for a URL that isn't a public
   * image (a private address, another scheme, too large, not png / jpeg / gif / webp).
   */
  fetchAsset(url: string): Promise<Asset> {
    return this.connection.request("asset.fetch", { url });
  }

  /**
   * Calls `callback` when another client or the agent changed a file: reload it, or show a
   * diff. Your own `fileChanged` is not sent back to you. Returns the function that stops it.
   */
  onFileChanged(callback: (change: FileChanged) => void): Unsubscribe {
    return this.broadcasts.fileChanges.add(callback);
  }

  /**
   * Tells every other client that you changed the file at `path` (absolute), for example after
   * saving it. Throws `DisconnectedError` when there is no connection.
   */
  fileChanged(path: string): void {
    this.connection.send({ topic: "file.changed", payload: { path, app: this.defaultApp() } });
  }

  /**
   * Calls `callback` when the daemon asks this client (and no other) for a secret, such as an API
   * key typed for `/login`: show a masked field and answer with `answerSecret`. The request is
   * never stored or logged by the daemon, and neither should you. Returns the function that stops
   * it.
   */
  onSecretRequest(callback: (request: SecretRequest) => void): Unsubscribe {
    return this.broadcasts.secretRequests.add(callback);
  }

  /**
   * Answers a secret request: the typed `value`, or nothing when the user cancelled. No reply
   * comes back. The daemon never stores or logs the value, and you should not either. Throws
   * `DisconnectedError` when there is no connection (the daemon drops the question then anyway).
   */
  answerSecret(id: string, value?: string): void {
    const payload = value === undefined ? { id } : { id, value };
    this.connection.send({ topic: "secret.answer", payload });
  }

  /**
   * Finds words in every session's conversation (or `options.session`'s): what the user said, the
   * agent's replies, tool calls' titles. Each word matches as a prefix and all must be there; the
   * best match comes first, with the words around it.
   */
  async search(
    query: string,
    options: { session?: string; limit?: number } = {},
  ): Promise<SessionSearchHit[]> {
    const { hits } = await this.connection.request("session.search", { query, ...options });
    return hits;
  }

  /**
   * What the agents cost over the last `days` days (default 30): per day, per project and per
   * harness, in USD, summed from the usage events the sessions log. `utcOffset` (minutes, east
   * positive) is where the days begin; default UTC.
   */
  spend(options: { days?: number; utcOffset?: number } = {}): Promise<SpendResult> {
    return this.connection.request("spend.get", options);
  }

  /**
   * Sends `text` to a session later, as the user would: at the time `at` (unix ms) or, with
   * `afterTurn`, when the turn that runs now ends. Kept by the daemon across restarts.
   */
  schedule(
    session: string,
    text: string,
    when: { at: number } | { afterTurn: true },
    options: { app?: string } = {},
  ): Promise<ScheduledPrompt> {
    const app = options.app ?? this.defaultApp();
    return this.connection.request("schedule.add", { session, app, text, ...when });
  }

  /** The prompts waiting to be sent, of one session or of all, the next due first. */
  async scheduled(session?: string): Promise<ScheduledPrompt[]> {
    const payload: { session?: string } = {};
    if (session !== undefined) payload.session = session;
    const { prompts } = await this.connection.request("schedule.list", payload);
    return prompts;
  }

  /** Drops a scheduled prompt before it is sent. */
  unschedule(id: string): Promise<void> {
    return this.connection.request("schedule.cancel", { id });
  }

  // ---- Live views (live.*): what an app shows while the agent drives it, for the user only ----

  /**
   * As the app: sends what `stream` (a tab, a canvas) shows now, a JPEG in base64 sized in CSS
   * pixels. The daemon passes it to the clients following the session that called this app last;
   * the agent never sees it. Throws `DisconnectedError` when there is no connection.
   */
  liveFrame(frame: Omit<LiveFrame, "app" | "session">): void {
    this.connection.send({ topic: "live.frame", payload: { ...frame, app: this.defaultApp() } });
  }

  /** As the app: `stream` stopped showing. */
  liveEnd(stream: string): void {
    this.connection.send({ topic: "live.end", payload: { app: this.defaultApp(), stream } });
  }

  /** As the app: the user takes over one of its streams, or hands it back. */
  onLiveControl(callback: (control: LiveControl) => void): Unsubscribe {
    return this.broadcasts.liveControl.add(callback);
  }

  /** As the app: the user's input into a stream they took over. */
  onLiveInput(callback: (input: LiveInput) => void): Unsubscribe {
    return this.broadcasts.liveInput.add(callback);
  }

  /** As a viewer: frames and ends of the live streams of the sessions this client follows. */
  onLive(callback: (message: LiveFrameMessage | LiveEndMessage) => void): Unsubscribe {
    return this.broadcasts.live.add(callback);
  }

  /** As a viewer: takes over what a stream shows (`take`), or hands it back. */
  async liveControl(app: string, stream: string, take: boolean): Promise<void> {
    await this.connection.request("live.control", { app, stream, take });
  }

  /** As a viewer, holding a stream: sends input into it, in the frame's CSS pixels. */
  liveInput(app: string, stream: string, events: LiveEvent[]): void {
    this.connection.send({ topic: "live.input", payload: { app, stream, events } });
  }

  /**
   * Marks the app as closed (presence `open: false`), then closes the connection for good.
   * Subscriptions end, and calls made afterwards reject with `DisconnectedError`.
   */
  async close(): Promise<void> {
    if (this.state.value === "closed") return;
    if (this.isOpen() && this.presence) {
      const closing = { ...this.presence, open: false };
      await this.connection.request("app.presence", closing).catch(() => {});
    }
    this.subscriptions.clear();
    this.connection.close();
  }

  private isOpen(): boolean {
    return this.state.value === "open";
  }

  private defaultApp(): string {
    if (this.presence) return this.presence.app;
    return this.options.client;
  }

  private async registerPresence(): Promise<void> {
    if (this.presence) await this.connection.request("app.presence", this.presence);
  }

  private take(frame: Envelope): void {
    this.broadcasts.take(frame);
    this.subscriptions.take(frame);
  }

  /**
   * The daemon forgets everything when it restarts, and a dropped connection loses what was sent
   * on it: follow the subscriptions again and refetch the lists. The replies fill `connectors`
   * and `sessions`.
   */
  private resumeAfterConnect(): void {
    this.subscriptions.resume();
    this.connection
      .request("connectors.list")
      .catch((thrown: unknown) => reportUnlessDisconnected(thrown, this.reportError));
    this.connection
      .request("session.list")
      .catch((thrown: unknown) => reportUnlessDisconnected(thrown, this.reportError));
  }
}
