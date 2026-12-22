// Wires the daemon's parts together. Used by main.ts and by tests (startTestDaemon).
import { mkdirSync } from "node:fs";
import { join } from "node:path";
import { findEnvKeys, getProviders } from "@earendil-works/pi-ai/compat";
import {
  type Agent,
  findAgent,
  listAgents,
  type McpServer,
} from "@neoworks-dev/neo-protocol/agent";
import { type OAuthProvider, oauthProviders } from "./accounts.ts";
import type {
  DiffContent,
  SessionInfo,
  SlashCommand,
  Theme,
} from "@neoworks-dev/neo-protocol/types";
import defaultTheme from "../../protocol/themes/default.json";
import { ActionRunner, neoUiTools } from "./actions.ts";
import { Surfaces, userSurfacesDir } from "./surfaces.ts";
import { Todos, todosTool } from "./todos.ts";
import { AssetStore } from "./assets.ts";
import { startAsDefault } from "./default-agent.ts";
import { FocusManager } from "./focus.ts";
import { ViewManager } from "./view/views.ts";
import { Gateway } from "./gateway/gateway.ts";
import { FileTools, type FileToolKit } from "./gateway/file-tools.ts";
import { mcpHandler } from "./gateway/mcp-server.ts";
import { McpServers, type McpServersOptions } from "./gateway/mcp-servers.ts";
import { ConnectorRegistry } from "./gateway/registry.ts";
import { uiLibraryText } from "./gateway/ui-library.ts";
import { createGuestAccounts } from "./guests/accounts.ts";
import { createDelegate } from "./guests/delegate.ts";
import {
  type GatewayRole,
  type GuestConfig,
  GuestManager,
  type GuestPrompts,
} from "./guests/guests.ts";
import { Harnesses } from "./harnesses.ts";
import { loadMcpServers, projectMcpAllowed } from "./gateway/mcp-config.ts";
import { loadPluginCommands, type PluginCommand, pluginPrompt } from "./plugins/commands.ts";
import {
  type AgentDefinition,
  type AgentDirs,
  agentDefinitionInfo,
  loadAgents,
  type SessionLoadout,
  sessionInstructions,
  sessionLoadout,
} from "./plugins/agents.ts";
import { Asker } from "./asker.ts";
import { ToolFolders, userToolsDir } from "./tool-folders.ts";
import { Commands, DAEMON_COMMANDS } from "./commands.ts";
import { slashMenu } from "./menu.ts";
import { PluginCommands } from "./plugins/command.ts";
import { Login } from "./login.ts";
import { MESSAGES_APP, Messenger } from "./messages.ts";
import { handoffSummary } from "./handoff.ts";
import { Permissions } from "./permissions.ts";
import { Review } from "./review.ts";
import { UiLint } from "./ui-lint.ts";
import { secretWaitMs, Settings } from "./settings.ts";
import { SessionSummaries } from "./summaries.ts";
import { type ConnectUpstream, connectMcp } from "./gateway/upstream.ts";
import { type Client, Hub, PROTOCOL_VERSION } from "./hub.ts";
import { AppAsks } from "./app-ask.ts";
import { AppMessages } from "./app-message.ts";
import { LiveRelay } from "./live.ts";
import { PromptScheduler } from "./schedule.ts";
import { SearchIndex } from "./search.ts";
import { Spend } from "./spend.ts";
import type { Logger } from "./log.ts";
import type { DaemonPaths } from "./paths.ts";
import type { RemoteListen } from "./remote.ts";
import { type BusServer, type DaemonInfoFile, startServer } from "./server.ts";
import { NotFoundError, SessionManager } from "./sessions.ts";
import { createGithub } from "./github.ts";
import { createTranscriber } from "./speech.ts";
import { SessionStore } from "./store.ts";
import type { ShowDontTellSetting } from "./told.ts";
import { Terminals } from "./terminals.ts";
import { Titles } from "./titles.ts";

import { VERSION } from "./version.ts";

export interface DaemonOptions {
  paths: DaemonPaths;
  agent: Agent;
  log: Logger;
  /** TCP port on 127.0.0.1; 0 picks a free one. */
  port: number;
  /** Also listen for other devices (remote.ts); none when absent. */
  remote?: RemoteListen | undefined;
  defaultCwd: string;
  /** The user's own tools folder; default NEO_TOOLS_DIR, else ~/.config/neo/tools. */
  toolsDir?: string;
  /** The user's surface files; default NEO_SURFACES_DIR, else ~/.config/neo/surfaces. */
  surfacesDir?: string;
  /** The user's agent definitions (/agent, agents.list); none besides projects' and plugins' without. */
  agentsDir?: string;
  /** Served to every client; the built-in default when absent. */
  theme?: Theme;
  /** Replaces the MCP client used to reach apps; for tests. */
  connectUpstream?: ConnectUpstream;
  /** Guest agents (see guests/config.ts); none when absent. */
  guests?: Record<string, GuestConfig>;
  /**
   * The neo harness delegate hands tasks to ("neo" subagents are new sessions of it). Defaults to
   * `agent` when that is neo; tests give one with a fake model.
   */
  neo?: Agent;
  /** Whether a model writes a session's title after its first message (default: yes). */
  titles?: boolean;
  /** How long a harness gets to tell its options for session.settings; for tests. */
  settingsTimeoutMs?: number;
  /**
   * Where /login keeps accounts (`authPath`, written) and where pi's are (`piAuthPath`, read
   * only). Default: auth.json in the data dir and no pi file; main.ts passes the harness's paths.
   */
  accounts?: { authPath?: string; piAuthPath?: string };
  /** The providers /login offers an account login for. Default: pi-ai's. */
  oauthProviders?: () => OAuthProvider[];
  /**
   * Where plugins are installed (plugins/registry.ts): /plugin works on it, and the enabled
   * plugins' commands, MCP servers and language servers are used. No plugins without.
   */
  plugins?: string;
  /** neo's file tools, which the gateway offers guests in place of their own (neo.ts). */
  fileTools?: FileToolKit;
  /**
   * The MCP servers the daemon runs (see gateway/mcp-config.ts): config.json, the enabled
   * plugins' `.mcp.json`, and the sessions' directories when config.json allows. None without.
   */
  mcp?: {
    configFile?: string;
    env?: Record<string, string | undefined>;
    servers?: McpServersOptions;
  };
}

export interface Daemon {
  info: DaemonInfoFile;
  store: SessionStore;
  sessions: SessionManager;
  hub: Hub;
  connectors: ConnectorRegistry;
  gateway: Gateway;
  focus: FocusManager;
  views: ViewManager;
  assets: AssetStore;
  guests: GuestManager;
  actions: ActionRunner;
  commands: Commands;
  settings: Settings;
  /** The folders of tool files (the user's, projects', sessions'): which may run, who sees them. */
  toolFolders: ToolFolders;
  titles: Titles;
  /** The agents a session can run on (harnesses.list). */
  harnesses: Harnesses;
  /** The MCP servers it runs; `reload` reads their configuration again (plugins changed). */
  mcp: { servers: McpServers; reload(): Promise<void> };
  /** Cancels running turns (waiting up to timeoutMs), closes listeners and the database. */
  stop(timeoutMs?: number): Promise<void>;
}

export async function createDaemon(options: DaemonOptions): Promise<Daemon> {
  const { paths, agent, log } = options;
  mkdirSync(paths.dataDir, { recursive: true, mode: 0o700 });
  const store = new SessionStore(paths.db);
  // Every session's conversation, searchable (session.search); kept beside the sessions, in memory
  // when they are.
  const search = new SearchIndex(
    paths.db === ":memory:" ? ":memory:" : join(paths.dataDir, "search.db"),
  );
  const stopSearch = search.follow(store);
  const assets = new AssetStore(join(paths.dataDir, "assets"));
  const connectors = new ConnectorRegistry(
    store,
    (endpoint) => stdioServers.connect(options.connectUpstream ?? connectMcp)(endpoint),
    log,
  );
  const stdioServers = new McpServers(connectors, log, options.mcp?.servers);
  // Surfaces (surfaces.ts): the ui_surface tool, /surface, and the files that open with a session.
  const surfaces = new Surfaces({
    store,
    dir: options.surfacesDir ?? userSurfacesDir(),
    plugins: options.plugins,
    apps: () => connectors.componentsOf(),
    // Defined further down; only called once the daemon runs.
    notice: (session, text, tone) => notice(session, text, tone),
    asker: () => asker,
  });
  /** Reads the MCP configuration and makes it the servers that run; one read at a time. */
  let mcpLoading: Promise<void> = Promise.resolve();
  const reloadMcp = (): Promise<void> => {
    if (!options.mcp && !options.plugins) return Promise.resolve();
    const { configFile, env } = options.mcp ?? {};
    const { plugins } = options;
    const run = async (): Promise<void> => {
      const projects: string[] = [];
      if (projectMcpAllowed(configFile)) {
        projects.push(options.defaultCwd, ...store.listSessions().map((row) => row.cwd));
      }
      const loaded = loadMcpServers({ configFile, plugins, projects, env });
      for (const problem of loaded.problems) log.warn(`mcp: ${problem}`);
      await stdioServers.set(loaded.servers);
    };
    mcpLoading = mcpLoading.then(run, run);
    return mcpLoading;
  };
  void reloadMcp();
  let focus: FocusManager | undefined;
  let server: BusServer | undefined;
  /**
   * The gateway for a session's agent. `role` says who else calls: subagents may not delegate,
   * ACP clients (guests and the session's own ACP harness) get text-only results with refs.
   */
  const mcpServers = (sessionId: string, role?: GatewayRole): McpServer[] => {
    if (!server) return [];
    const { url, token } = server.info;
    const headers = [
      { name: "authorization", value: `Bearer ${token}` },
      { name: "x-neo-session", value: sessionId },
    ];
    if (role?.guest === true) headers.push({ name: "x-neo-guest", value: role.name });
    if (role?.text === true) headers.push({ name: "x-neo-text", value: "1" });
    if (role?.files === true) headers.push({ name: "x-neo-files", value: role.name });
    return [{ name: "neo", url: `${url}/mcp`, headers }];
  };
  const settings = new Settings(store, agent.name);
  const asker = new Asker((session, event) => {
    store.append(session, event);
  });
  const toolFolders = new ToolFolders({
    store,
    asker,
    agent: agent.name,
    log,
    dataDir: paths.dataDir,
    userFolder: options.toolsDir ?? userToolsDir(),
    enabled: () => settings.projectTools(),
  });
  // A tool call may have written a tool file: the user is asked about it at once, not next turn.
  // Unless they just allowed that write with the whole file in its diff: that was the question.
  const diffsAsked = new Map<string, { diffs: DiffContent[]; allow: Set<string> }>();
  store.onAppend((record) => {
    const { event } = record;
    if (event.type === "permission_request") {
      const diffs = (event.content ?? []).filter((c): c is DiffContent => c.type === "diff");
      const allow = event.options.filter((o) => o.kind.startsWith("allow")).map((o) => o.id);
      if (diffs.length > 0) diffsAsked.set(event.id, { diffs, allow: new Set(allow) });
    } else if (event.type === "permission_resolved") {
      const asked = diffsAsked.get(event.id);
      diffsAsked.delete(event.id);
      if (asked === undefined || event.option === undefined || !asked.allow.has(event.option)) {
        return;
      }
      for (const diff of asked.diffs) toolFolders.vouch(diff.path, diff.newText);
    } else if (event.type === "tool_call_update" && event.status === "completed") {
      toolFolders.check(record.session);
    }
  });
  const permissions = new Permissions({
    asker,
    approvals: (session) => settings.approvals(session),
    cwd: (session) => store.getSession(session)?.cwd ?? options.defaultCwd,
    fileChanged: (path, session) => hub.fileChanged({ path, app: "agent", session }),
    secretWait: () => secretWaitMs(settings.secretWait()),
  });
  /** The harness a session runs on: its choice if that still exists, else the daemon's agent. */
  const harnessOf = (session: string): string => {
    const name = settings.harness(session);
    return name === agent.name || guests.has(name) ? name : agent.name;
  };
  /** The agent definitions a session in `cwd` can run as (/agent): the winner of a name first. */
  const agentDefinitions = (cwd: string): AgentDefinition[] => {
    // Beside src/ and beside last-good/, the bundle `neo serve` runs (apps/cli/serve.go).
    const dirs: AgentDirs = { builtin: join(import.meta.dir, "..", "agents") };
    if (options.agentsDir !== undefined) dirs.user = options.agentsDir;
    if (options.plugins !== undefined) dirs.plugins = options.plugins;
    return loadAgents(cwd, dirs);
  };
  /** The definition the session runs as, read as an agent starts. */
  const definitionOf = (session: string): AgentDefinition | undefined => {
    const name = settings.agent(session);
    const cwd = store.getSession(session)?.cwd;
    if (name === undefined || cwd === undefined) return undefined;
    return findAgent(agentDefinitions(cwd), name);
  };
  /** What it adds to the system prompt. */
  const agentInstructions = (session: string): string | undefined => {
    const found = definitionOf(session);
    return found === undefined ? undefined : sessionInstructions(found);
  };
  /** What it says the session's own agent loads; nothing without one. */
  const loadout = (session: string): SessionLoadout => {
    const found = definitionOf(session);
    if (found === undefined) return {};
    return sessionLoadout(found);
  };
  // "Show, don't tell." (/settings): each agent is told with its next prompt, and given the UI
  // library as ui_library would return it then. `session`: asked for that session's own agent,
  // whose definition may say otherwise.
  const showDontTell = (session?: string): ShowDontTellSetting => {
    const own = session === undefined ? undefined : loadout(session).showDontTell;
    return {
      on: own ?? settings.showDontTell(),
      library: () => uiLibraryText(connectors.componentsOf(), connectors.openApps()),
    };
  };
  const authPath = options.accounts?.authPath ?? join(paths.dataDir, "auth.json");
  const piAuthPath = options.accounts?.piAuthPath ?? join(paths.dataDir, "pi-auth.json");
  const guests = new GuestManager({
    accounts: createGuestAccounts({ authPath, piAuthPath }),
    configs: options.guests ?? {},
    log,
    append: (session, event) => {
      store.append(session, event);
    },
    cwd: (session) => store.getSession(session)?.cwd ?? options.defaultCwd,
    mcpServers,
    connectors: (session) => connectors.snapshot((app) => toolFolders.visible(app, session)),
    focus: (session) => focus?.focusOf(session),
    showDontTell,
    settings: (session, guest) => settings.get(session, guest),
    asker,
    approvals: (session) => settings.approvals(session),
    guard: permissions.guard,
    handoff: (session, harness, all) => handoffSummary(store, session, harness, agent.name, all),
    storeImage: (data, mime) => assets.put({ bytes: Buffer.from(data, "base64"), mime }).handle,
    neo: options.neo ?? (agent.name === "neo" ? agent : undefined),
    resolveAsset: (handle) => assets.resolve(handle),
    requestPermission: (session, name) => permissions.hook(session, name),
    // The session's agent definition, the user's words, neo's file tools.
    prompts: (harness, session) => {
      const prompts: GuestPrompts = {};
      const instructions = session === undefined ? undefined : agentInstructions(session);
      if (instructions !== undefined) prompts.agent = instructions;
      if (session !== undefined) {
        const { disallowedTools, plugins } = loadout(session);
        if (disallowedTools !== undefined) prompts.disallowedTools = disallowedTools;
        if (plugins !== undefined) prompts.plugins = plugins;
      }
      const addition = settings.promptAddition();
      if (addition !== undefined) prompts.addition = addition;
      if (settings.guestTools(harness) === "neo") prompts.fileTools = true;
      return prompts;
    },
    // Not for a delegation's own session: subagents don't start subagents.
    nativeSubagents: (session) =>
      settings.subagents() !== "delegate" && store.getSession(session)?.parent === undefined,
    // Claude Code going on by itself once a background command or subagent ended.
    stopTurn: (session) => sessions.stopTurn(session),
    ownTurn: (session, title) =>
      sessions.ownTurn(session, "background", `${title} went on by itself`),
    alwaysAskForAgents: () => settings.alwaysAskForAgents(),
    changed: (session) => sessions.changed(session),
  });
  /** The names a plugin's command may not take: what the daemon answers itself, and the guests'. */
  const reservedCommands = (): Set<string> => new Set([...DAEMON_COMMANDS, ...guests.names()]);
  const pluginCommands = (): PluginCommand[] =>
    loadPluginCommands(options.plugins, reservedCommands());
  /** What each session was last told neo's commands are, as JSON. */
  const toldCommands = new Map<string, string>();
  /** Puts neo's commands (the enabled plugins') in the session's log when they have changed. */
  const announceCommands = (session: string): void => {
    if (!options.plugins || harnessOf(session) !== agent.name) return;
    const commands = pluginCommands().map((command): SlashCommand => {
      const out: SlashCommand = { name: command.name, description: command.description };
      if (command.hint !== undefined) out.hint = command.hint;
      return out;
    });
    const now = JSON.stringify(commands);
    let told = toldCommands.get(session);
    if (told === undefined) {
      told = "[]";
      for (const record of store.read(session, 1)) {
        const { event } = record;
        if (event.type === "commands_available" && event.harness === agent.name) {
          told = JSON.stringify(event.commands);
        }
      }
    }
    toldCommands.set(session, now);
    if (told !== now) {
      store.append(session, { type: "commands_available", harness: agent.name, commands });
    }
  };
  const summaries = new SessionSummaries(store);
  const messenger = new Messenger({
    append: (session, event) => {
      store.append(session, event);
    },
    wake: (session) => sessions.wake(session),
  });
  // Whatever the user writes gives agents a fresh allowance of messages.
  store.onAppend(({ session, event }) => {
    if (event.type !== "user_message") return;
    if (event.app !== MESSAGES_APP && event.app !== "delegate") messenger.newRound(session);
  });
  // Prompts the user set to be sent later (schedule.*). It sends through the hub and asks the
  // sessions, both made below; it only needs them once something is due.
  const scheduler = new PromptScheduler({
    store,
    send: ({ session, app, text }) => hub.sendInput(session, app, text),
    running: (session) => sessions.info(session)?.state === "running",
    exists: (session) => sessions.info(session) !== undefined,
    changed: (session) => sessions.changed(session),
    log,
  });
  const sessions = new SessionManager(store, agent, {
    describe: (sessionId) => {
      const info: Partial<SessionInfo> = {
        ...summaries.get(sessionId),
        harness: harnessOf(sessionId),
        approvals: settings.approvals(sessionId),
      };
      const agentName = settings.agent(sessionId);
      if (agentName !== undefined) info.agent = agentName;
      const scheduled = scheduler.list(sessionId);
      if (scheduled.length > 0) info.scheduled = scheduled;
      const asking = asker.asking(sessionId);
      if (asking > 0) info.asking = asking;
      if (store.unseen(sessionId)) info.unseen = true;
      const waitingOn = guests.waitingOn(sessionId);
      if (waitingOn !== undefined) info.waitingOn = waitingOn;
      return info;
    },
    defaultCwd: options.defaultCwd,
    resolveAsset: (handle) => assets.resolve(handle),
    log,
    connectors: (sessionId) => connectors.snapshot((app) => toolFolders.visible(app, sessionId)),
    turnStarted: (sessionId) => toolFolders.check(sessionId),
    focus: (sessionId) => focus?.focusOf(sessionId),
    showDontTell,
    mcpServers: (sessionId) => mcpServers(sessionId),
    guest: (sessionId, name) => guests.turnSession(sessionId, name),
    ownTurn: (sessionId) => guests.ownTurnSession(sessionId),
    harness: harnessOf,
    agents: (name) => (guests.has(name) ? guests.agent(name) : undefined),
    settings: (sessionId, harness) => settings.get(sessionId, harness),
    // A tool the user declined stops the turn: the model doesn't go on without it.
    requestPermission: (sessionId) =>
      permissions.hook(sessionId, agent.name, () => sessions.stopTurn(sessionId)),
    safeSearch: () => settings.safeSearch(),
    promptAddition: () => settings.promptAddition(),
    agentInstructions,
    work: (sessionId) => loadout(sessionId).work ?? settings.work(),
    disallowedTools: (sessionId) => loadout(sessionId).disallowedTools,
    created: (sessionId) => {
      settings.inheritHarness(sessionId, (name) => name === agent.name || guests.has(name));
      surfaces.openAlways(sessionId);
      // A new directory may bring its own .mcp.json.
      if (projectMcpAllowed(options.mcp?.configFile)) void reloadMcp();
      announceCommands(sessionId);
    },
    startAsDefault: (sessionId) => {
      startAsDefault(
        {
          settings,
          agents: agentDefinitions,
          harnesses: () => [agent.name, ...guests.names()],
          log,
        },
        sessionId,
        store.getSession(sessionId)?.cwd ?? options.defaultCwd,
      );
      // It may have moved the session onto neo.
      announceCommands(sessionId);
    },
    takeMessages: (sessionId) => messenger.take(sessionId, undefined),
    steer: () => settings.steer(),
    waiting: (sessionId) => guests.waitingOn(sessionId) !== undefined,
    backgroundEnded: (sessionId, text) => messenger.tell(sessionId, "background", text),
  });
  // After the summaries, so the start of a first message names the session before a model does.
  const titles = new Titles({
    store,
    settings,
    log,
    main: agent.name,
    can: (harness) =>
      harness === agent.name ? agent.generateText !== undefined : guests.has(harness),
    generate: (harness, params) =>
      harness === agent.name && agent.generateText
        ? agent.generateText(params)
        : guests.generateText(harness, params),
    changed: (session) => sessions.changed(session),
    auto: options.titles ?? true,
  });
  sessions.recoverInterruptedTurns();
  // A deleted session takes what was kept for it along (views drop theirs once they exist).
  sessions.onRemove((session) => {
    summaries.forget(session);
    guests.forget(session);
    asker.forget(session);
    toolFolders.forget(session);
    toldCommands.delete(session);
  });
  // A guest works where it was started: one that moved (/cd) starts its guests over.
  sessions.onMove((session) => guests.stop(session));
  // Sessions nobody wrote in are deleted once nothing follows them (see Hub); after a restart
  // nothing does yet. Before the focus is made, so it never starts on one that is gone.
  sessions.pruneEmpty();
  const delegate = createDelegate({
    guests,
    asker,
    sessions,
    store,
    messenger,
    settings: (session, guest) => settings.get(session, guest),
    append: (session, event) => {
      store.append(session, event);
    },
    main: harnessOf,
    approvals: (session) => settings.approvals(session),
    cwd: (session) => store.getSession(session)?.cwd ?? options.defaultCwd,
    autoApprove: (session) => settings.approvals(session) === "auto",
    alwaysAsk: () => settings.alwaysAskForAgents(),
    // Only an agent that has subagents of its own gives up delegate for them.
    nativeOnly: (session) => {
      const harness = harnessOf(session);
      return (
        settings.subagents() === "native" && guests.has(harness) && guests.ownSubagents(harness)
      );
    },
  });
  // The user cancelling a turn stops the session's background subagents with it.
  sessions.onCancel((session) => {
    delegate.stopBackground(session);
  });
  const todos = new Todos(store);
  const live = new LiveRelay<Client>();
  // Apps asking the user (Kit before it acts in a page): asked through the asker like the daemon's
  // own questions; a cancelled turn declines them.
  const appAsks = new AppAsks<Client>({
    asker,
    current: () => focus?.current().session,
    exists: (session) => sessions.info(session) !== undefined,
    title: (app) => connectors.presenceOf(app)?.title,
  });
  sessions.onCancel((session) => appAsks.cancel(session));
  // Apps telling the agent something (Kit, when a chat a bot watches is answered): a message to
  // `main` through the messenger, which wakes it when idle.
  const appMessages = new AppMessages({
    deliver: (session, app, text) => messenger.fromApp(session, app, text),
    current: () => focus?.current().session,
    exists: (session) => sessions.info(session) !== undefined,
  });
  const gateway = new Gateway(connectors, {
    log,
    called: (app, session) => live.called(app, session),
    visible: (app, session) => toolFolders.visible(app, session),
    // A subagent changes the list as itself, the session's agent as its harness.
    todos: (session, guest, args) => todosTool(todos, session, guest ?? harnessOf(session), args),
    surfaces: (session, args) => surfaces.tool(session, args),
    resolveAsset: (handle) => assets.resolve(handle),
    recordResult: (session, result) => {
      store.append(session, result);
    },
    delegate: delegate.run,
    models: delegate.models,
    messages: messenger,
    focus: (app, session) => {
      try {
        focus?.move({ app, session }, "agent");
        return undefined;
      } catch (err) {
        return err instanceof Error ? err.message : String(err);
      }
    },
  });
  focus = new FocusManager(store, sessions, connectors, log);
  const views = new ViewManager(
    store,
    (tool) => connectors.template(tool),
    log,
    (session) => neoUiTools({ store, gateway }, session),
    () => connectors.library(),
  );
  sessions.onRemove((session) => views.forget(session));
  sessions.onRemove((session) => search.forget(session));
  sessions.onRemove((session) => scheduler.forget(session));
  // Made further down, once the hub is there; the actions' Revert reaches it then.
  let review: Review | undefined;
  const actions = new ActionRunner({
    store,
    sessions,
    connectors,
    gateway,
    views,
    asker,
    cancelAgent: (session, id) => delegate.cancel(session, id) || guests.cancelNative(session, id),
    todos,
    surfaces,
    revertFile: (session, turn, path) =>
      review?.revertTurnFile(session, turn, path) ?? Promise.resolve(false),
  });
  const notice = (session: string, text: string, tone?: "muted" | "danger"): void => {
    store.append(
      session,
      tone === undefined ? { type: "notice", text } : { type: "notice", text, tone },
    );
  };
  const login = new Login({
    asker,
    log,
    notice,
    authPath,
    piAuthPath,
    oauthProviders: options.oauthProviders ?? oauthProviders,
    apiProviders: getProviders,
    envKeys: (provider) => findEnvKeys(provider) ?? [],
  });
  const plugins = options.plugins;
  const pluginCommand =
    plugins === undefined
      ? undefined
      : new PluginCommands({
          dir: plugins,
          notice,
          changed: async (session) => {
            await reloadMcp();
            announceCommands(session);
          },
          cwd: (session) => store.getSession(session)?.cwd ?? options.defaultCwd,
          asker,
        });
  const commands = new Commands({
    plugins: pluginCommand,
    surfaces,
    sessions,
    guests,
    settings,
    titles,
    asker,
    login,
    log,
    notice,
    tell: (session, note, about) => {
      store.append(session, { type: "user_note", note, about });
    },
    main: agent.name,
    harness: harnessOf,
    harnesses: () => [agent.name, ...guests.names()],
    agents: agentDefinitions,
    settingsTimeoutMs: options.settingsTimeoutMs,
  });
  const harnessOptions: ConstructorParameters<typeof Harnesses>[0] = {
    store,
    settings,
    guests,
    authPaths: [authPath, piAuthPath],
  };
  if (agent.name === "neo") harnessOptions.own = agent.name;
  const harnesses = new Harnesses(harnessOptions);
  const terminals = new Terminals({ home: options.defaultCwd });
  const spends = new Spend(store);
  const hub = new Hub(
    store,
    sessions,
    { version: VERSION, pid: process.pid, startedAt: Date.now() },
    log,
    {
      connectors,
      focus,
      views,
      theme: options.theme ?? defaultTheme,
      userSettings: {
        get: () => settings.userSettings(),
        onChange: (listener) => settings.onToggle(listener),
      },
      assets,
      transcribe: createTranscriber({ accounts: { authPath, piAuthPath } }),
      github: createGithub(),
      action: (action, from) => actions.run(action, from),
      command: (session, text, context) => commands.run(session, text, context),
      expand: (session, text) => {
        announceCommands(session);
        if (!options.plugins || harnessOf(session) !== agent.name) return undefined;
        return pluginPrompt(pluginCommands(), text);
      },
      settings: (session, known) => commands.settings(session, known),
      menu: (session) => {
        const harness = harnessOf(session);
        let offered: SlashCommand[] = [];
        for (const { event } of store.readTypes(session, ["commands_available"])) {
          if (event.type === "commands_available" && event.harness === harness) {
            offered = event.commands;
          }
        }
        return slashMenu({
          guests: guests.names().map((name) => ({ name, title: guests.title(name) })),
          harnesses: [agent.name, ...guests.names()],
          harness,
          offered,
        });
      },
      harnesses: () => harnesses.list(),
      agents: (cwd) =>
        listAgents(agentDefinitions(cwd ?? options.defaultCwd)).map(agentDefinitionInfo),
      runAs: (session, name) => commands.runAs(session, name),
      terminals,
      remoteTerminals: options.remote?.terminals !== false,
      live,
      appAsks,
      appMessages,
      callApp: async (app, tool, args) => {
        if (
          !connectors.isOpen(app) ||
          !connectors.connector(app)?.tools.some((t) => t.name === tool)
        ) {
          throw new NotFoundError(`${app} isn't open or has no tool ${tool}`);
        }
        const result = await gateway.call("tools_call", { name: `${app}.${tool}`, args });
        const text = result.content.flatMap((c) => (c.type === "text" ? [c.text] : [])).join("\n");
        return { error: result.isError === true, text, structured: result.structuredContent };
      },
      search,
      spend: (days, utcOffset) => spends.of({ days, utcOffset, now: Date.now(), main: agent.name }),
      schedule: scheduler,
    },
  );
  scheduler.start();
  // The agent's write/edit results carry diffs; each one means a file changed on disk.
  store.onAppend(({ session, event }) => {
    if (event.type !== "tool_call_update") return;
    for (const content of event.content ?? []) {
      if (content.type === "diff") hub.fileChanged({ path: content.path, app: "agent", session });
    }
  });
  // In edits mode the turn's edits are already written; a card offers to put them back.
  review = new Review({
    store,
    asker,
    approvals: (session) => settings.approvals(session),
    fileChanged: (path, session) => hub.fileChanged({ path, app: "agent", session }),
    prompt: (session, app, text) => sessions.input(session, app, text),
    log,
  });
  // UI that ran long is told to the agent with its next prompt.
  new UiLint(store, () => connectors.componentsOf());
  try {
    const serverOptions: Parameters<typeof startServer>[1] = {
      paths,
      port: options.port,
      protocol: PROTOCOL_VERSION,
      mcp: mcpHandler(
        gateway,
        // neo's file tools, for a guest that works with them in place of its own.
        options.fileTools &&
          new FileTools({
            kit: options.fileTools,
            cwd: (session) => store.getSession(session)?.cwd ?? options.defaultCwd,
            resolveAsset: (handle) => assets.resolve(handle),
            ask: (session, agent) => permissions.hook(session, agent),
            changed: (path, session) => hub.fileChanged({ path, app: "agent", session }),
          }),
      ),
      assets,
      log,
    };
    if (options.remote) {
      serverOptions.remote = options.remote;
      serverOptions.onRemoteError = (message) => log.warn(`no remote listener: ${message}`);
    }
    server = await startServer(hub, serverOptions);
  } catch (err) {
    store.close();
    throw err;
  }
  const started = server;
  return {
    info: started.info,
    store,
    sessions,
    hub,
    connectors,
    gateway,
    focus,
    views,
    assets,
    guests,
    actions,
    commands,
    settings,
    toolFolders,
    titles,
    harnesses,
    mcp: { servers: stdioServers, reload: reloadMcp },
    async stop(timeoutMs = 2000) {
      await started.stop();
      terminals.closeAll();
      await sessions.shutdown(timeoutMs);
      await delegate.shutdown(timeoutMs);
      asker.dropAll();
      guests.shutdown();
      await mcpLoading.catch(() => undefined);
      await stdioServers.close();
      await connectors.close();
      hub.close();
      scheduler.close();
      stopSearch();
      search.close();
      store.close();
    },
  };
}
