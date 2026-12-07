// Daemon entry point: `bun run daemon` (or `bun run daemon/src/main.ts`).
//
// Env: NEO_SOCKET, NEO_DATA_DIR (see paths.ts), NEO_PORT (TCP, default: any free port);
// NEO_REMOTE=tailscale also listens for other devices, NEO_REMOTE_PORT; both override
// config.json's "remote" (see remote.ts);
// NEO_AGENT=neo|echo (default neo); NEO_SERVICES=none skips the background services (lsp);
// NEO_TITLES=off keeps a model from writing session titles (/title still does, see titles.ts);
// guests (Claude Code, Codex) are configured in guests/config.ts (NEO_GUESTS=none: none);
// neo's model and keys: config.json and the accounts (see neo.ts, credentials.ts).
import { readFileSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
import type { Agent } from "@neoworks-dev/neo-protocol/agent";
import { createDaemon } from "./daemon.ts";
import { createEchoAgent } from "./echo-agent.ts";
import { loadGuestConfigs } from "./guests/config.ts";
import { createLogger, type Logger } from "./log.ts";
import { createNeo, neoFileTools } from "./neo.ts";
import { authPaths, neoConfigDir, remoteTokenPath, resolvePaths } from "./paths.ts";
import { remoteFromEnv } from "./remote.ts";
import { servicesFor, startServices } from "./services.ts";
import { loadTheme } from "./theme.ts";

function createAgent(name: string, log: Logger): Agent {
  if (name === "echo") return createEchoAgent();
  if (name !== "neo") throw new Error(`unknown NEO_AGENT ${name} (expected neo or echo)`);
  return createNeo(log);
}

/** config.json's object for the daemon's own settings; neo.ts reads (and checks) it for neo. */
function configJson(log: Logger): unknown {
  try {
    return JSON.parse(readFileSync(join(neoConfigDir(), "config.json"), "utf8"));
  } catch (error) {
    if (!(error instanceof Error && "code" in error && error.code === "ENOENT")) {
      log.warn(`config.json: ${error instanceof Error ? error.message : String(error)}`);
    }
    return undefined;
  }
}

async function main(): Promise<void> {
  const log = createLogger();
  const paths = resolvePaths();
  // Tailscale may not be up yet at login: the daemon starts without the remote listener then.
  const remote = remoteFromEnv(process.env, remoteTokenPath(paths), undefined, configJson(log));
  if (remote && "error" in remote) log.warn(`no remote listener: ${remote.error}`);
  const listen = remote && !("error" in remote) ? remote : undefined;
  const daemon = await createDaemon({
    paths,
    agent: createAgent(process.env.NEO_AGENT ?? "neo", log),
    log,
    port: Number(process.env.NEO_PORT ?? 0),
    remote: listen,
    defaultCwd: homedir(),
    theme: loadTheme(process.env, log),
    guests: loadGuestConfigs(),
    titles: process.env.NEO_TITLES !== "off",
    accounts: authPaths(),
    plugins: join(neoConfigDir(), "plugins"),
    agentsDir: join(neoConfigDir(), "agents"),
    fileTools: neoFileTools,
    mcp: { configFile: join(neoConfigDir(), "config.json") },
  });
  log.info(`listening on ${paths.socket} and ${daemon.info.url}, data in ${paths.dataDir}`);
  if (daemon.info.remote) log.info(`remote devices: ${daemon.info.remote} (pair: bun run pair)`);
  const wanted = (): string[][] => {
    const commands: string[][] = [];
    if (process.env.NEO_SERVICES !== "none") {
      commands.push(...servicesFor(daemon.settings.work() ?? "coding"));
      // The tools service: the user's folder, and each project's and session's with a file allowed.
      commands.push(...daemon.toolFolders.commands());
    }
    return commands;
  };
  const services = startServices(
    wanted(),
    {
      ...process.env,
      NEO_SOCKET: paths.socket,
      NEO_DAEMON_PID: String(process.pid),
    },
    log,
  );
  // What the user does with neo decides which services run.
  daemon.settings.onToggle(() => services.set(wanted()));
  // And so does which tool files the user allows to run.
  daemon.toolFolders.onChange(() => services.set(wanted()));

  let stopping = false;
  const stop = async (signal: string): Promise<void> => {
    if (stopping) return;
    stopping = true;
    log.info(`${signal}: shutting down`);
    await services.stop();
    await daemon.stop();
    process.exit(0);
  };
  process.on("SIGINT", () => void stop("SIGINT"));
  process.on("SIGTERM", () => void stop("SIGTERM"));
}

try {
  await main();
} catch (err) {
  process.stderr.write(`neo daemon: ${err instanceof Error ? err.message : String(err)}\n`);
  process.exit(1);
}
