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

/** From the environment: where to listen remotely, or undefined when off or not on a tailnet. */
export function remoteFromEnv(
  env: Record<string, string | undefined>,
  tokenPath: string,
  address: () => string | undefined = tailscaleAddress,
): RemoteListen | { error: string } | undefined {
  const mode = env.NEO_REMOTE;
  if (mode === undefined || mode === "" || mode === "off") return undefined;
  if (mode !== "tailscale")
    return { error: `unknown NEO_REMOTE ${mode} (expected tailscale or off)` };
  const hostname = address();
  if (!hostname)
    return { error: "NEO_REMOTE=tailscale, but this machine has no Tailscale address" };
  const port = Number(env.NEO_REMOTE_PORT ?? DEFAULT_REMOTE_PORT);
  if (!Number.isInteger(port) || port <= 0 || port > 65535) {
    return { error: `bad NEO_REMOTE_PORT ${env.NEO_REMOTE_PORT}` };
  }
  return { hostname, port, token: remoteToken(tokenPath) };
}
