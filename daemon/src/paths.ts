// Where the daemon keeps its socket and data. The Go CLI resolves the socket the same way.
import { homedir, userInfo } from "node:os";
import { dirname, join } from "node:path";

export interface DaemonPaths {
  socket: string;
  /** Discovery file for clients that can't use the socket: TCP url + token. */
  info: string;
  dataDir: string;
  db: string;
}

export function resolvePaths(env: Record<string, string | undefined> = process.env): DaemonPaths {
  let socket = env.NEO_SOCKET;
  if (!socket && env.XDG_RUNTIME_DIR) socket = join(env.XDG_RUNTIME_DIR, "neo", "bus.sock");
  if (!socket) socket = join("/tmp", `neo-${userInfo().uid}`, "bus.sock");

  let dataDir = env.NEO_DATA_DIR;
  if (!dataDir && env.XDG_DATA_HOME) dataDir = join(env.XDG_DATA_HOME, "neo");
  if (!dataDir) dataDir = join(homedir(), ".local", "share", "neo");

  return {
    socket,
    info: join(dirname(socket), "daemon.json"),
    dataDir,
    db: join(dataDir, "sessions.db"),
  };
}

/** The remote listener's token (remote.ts), kept across restarts so paired devices stay paired. */
export function remoteTokenPath(paths: Pick<DaemonPaths, "dataDir">): string {
  return join(paths.dataDir, "remote.json");
}

/** Where neo keeps its configuration: $XDG_CONFIG_HOME/neo. */
export function neoConfigDir(env: Record<string, string | undefined> = process.env): string {
  return join(env.XDG_CONFIG_HOME || join(env.HOME || homedir(), ".config"), "neo");
}

/** The accounts file (NEO_AUTH, else in the data dir) and pi's, which is read only. */
export interface AuthPaths {
  authPath: string;
  piAuthPath: string;
}

export function authPaths(env: Record<string, string | undefined> = process.env): AuthPaths {
  const home = env.HOME || homedir();
  const dataDir =
    env.NEO_DATA_DIR ||
    (env.XDG_DATA_HOME ? join(env.XDG_DATA_HOME, "neo") : join(home, ".local", "share", "neo"));
  return {
    authPath: env.NEO_AUTH || join(dataDir, "auth.json"),
    piAuthPath: env.NEO_PI_AUTH || join(home, ".pi", "agent", "auth.json"),
  };
}
