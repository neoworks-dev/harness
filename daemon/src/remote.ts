// Remote clients (the phone app) reach the daemon on the machine's Tailscale address, with a
// token that stays the same across restarts so a paired device keeps working. Opt-in:
// NEO_REMOTE=tailscale; NEO_REMOTE_PORT picks the port (default 7710).
import { randomBytes } from "node:crypto";
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { type NetworkInterfaceInfo, networkInterfaces } from "node:os";
import { dirname } from "node:path";

export const DEFAULT_REMOTE_PORT = 7710;

export interface RemoteListen {
  hostname: string;
  port: number;
  token: string;
  /** Whether paired devices may open shells here (terminal.*): on unless false. config.json `remote.terminals`. */
  terminals?: boolean;
}

/** Whether an IPv4 address is in Tailscale's range, 100.64.0.0/10 (CGNAT). */
export function isTailscaleAddress(address: string): boolean {
  const parts = address.split(".").map(Number);
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) {
    return false;
  }
  const [a, b] = parts as [number, number, number, number];
  return a === 100 && b >= 64 && b <= 127;
}

type Interface = Pick<NetworkInterfaceInfo, "address" | "family" | "internal">;

/** The machine's Tailscale IPv4 address, if it is on a tailnet. */
export function tailscaleAddress(
  interfaces: Record<string, Interface[] | undefined> = networkInterfaces(),
): string | undefined {
  for (const infos of Object.values(interfaces)) {
    for (const info of infos ?? []) {
      if (info.family === "IPv4" && !info.internal && isTailscaleAddress(info.address)) {
        return info.address;
      }
    }
  }
  return undefined;
}

/** The remote token kept at `path` (mode 0600), made the first time. */
export function remoteToken(path: string): string {
  if (existsSync(path)) {
    const stored: unknown = JSON.parse(readFileSync(path, "utf8"));
    if (typeof stored === "object" && stored !== null && "token" in stored) {
      const { token } = stored;
      if (typeof token === "string" && token.length >= 32) return token;
    }
  }
  const token = randomBytes(32).toString("hex");
  mkdirSync(dirname(path), { recursive: true, mode: 0o700 });
  writeFileSync(path, `${JSON.stringify({ token }, null, 2)}\n`, { mode: 0o600 });
  chmodSync(path, 0o600);
  return token;
}

/**
 * What a device needs to pair: `neo://pair?url=ws://host:port&token=…`. The app reads the bus at
 * `${url}/bus` and assets at `${url.replace("ws", "http")}/assets`.
 */
export function pairingUri(url: string, token: string): string {
  return `neo://pair?url=${encodeURIComponent(url)}&token=${token}`;
}

/**
 * config.json's `remote`: `"tailscale"`, `"off"`, or
 * `{ "listen": "tailscale", "port": 7710, "terminals": false }` (terminals: whether paired
 * devices may open shells; on unless false). The daemon is started by whichever client finds it
 * down, so its environment is not a place a setting stays; config.json is. NEO_REMOTE /
 * NEO_REMOTE_PORT override it.
 */
export function remoteSetting(config: unknown): {
  mode?: string;
  port?: string;
  terminals?: boolean;
} {
  if (typeof config !== "object" || config === null || !("remote" in config)) return {};
  const remote = config.remote;
  if (typeof remote === "string") return { mode: remote };
  if (typeof remote === "object" && remote !== null) {
    const setting: { mode?: string; port?: string; terminals?: boolean } = {};
    if ("listen" in remote && typeof remote.listen === "string") setting.mode = remote.listen;
    if ("port" in remote && typeof remote.port === "number") setting.port = String(remote.port);
    if ("terminals" in remote && typeof remote.terminals === "boolean") {
      setting.terminals = remote.terminals;
    }
    return setting;
  }
  return { mode: String(remote) };
}

/**
 * Where to listen remotely (the environment over config.json's `remote`), or undefined when off.
 * An error says why it can't: an unknown mode, no Tailscale address, a bad port.
 */
export function remoteFromEnv(
  env: Record<string, string | undefined>,
  tokenPath: string,
  address: () => string | undefined = tailscaleAddress,
  config?: unknown,
): RemoteListen | { error: string } | undefined {
  const setting = remoteSetting(config);
  const mode = env.NEO_REMOTE || setting.mode;
  if (mode === undefined || mode === "" || mode === "off") return undefined;
  if (mode !== "tailscale") return { error: `unknown remote ${mode} (expected tailscale or off)` };
  const hostname = address();
  if (!hostname) return { error: "remote is tailscale, but this machine has no Tailscale address" };
  const given = env.NEO_REMOTE_PORT || setting.port;
  const port = Number(given ?? DEFAULT_REMOTE_PORT);
  if (!Number.isInteger(port) || port <= 0 || port > 65535) {
    return { error: `bad remote port ${given}` };
  }
  return { hostname, port, token: remoteToken(tokenPath), terminals: setting.terminals !== false };
}
