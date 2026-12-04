// `bun run pair`: shows what a phone needs to pair with the running daemon's remote listener
// (NEO_REMOTE=tailscale), as a QR code when qrencode is installed and as text.
import { existsSync, readFileSync } from "node:fs";
import { remoteTokenPath, resolvePaths } from "./paths.ts";
import { pairingUri, remoteToken } from "./remote.ts";
import type { DaemonInfoFile } from "./server.ts";

const paths = resolvePaths();
if (!existsSync(paths.info)) {
  process.stderr.write("neo pair: the daemon is not running\n");
  process.exit(1);
}
function readInfo(path: string): Partial<DaemonInfoFile> {
  return JSON.parse(readFileSync(path, "utf8"));
}
const info = readInfo(paths.info);
if (!info.remote) {
  process.stderr.write(
    "neo pair: the daemon has no remote listener; start it with NEO_REMOTE=tailscale\n",
  );
  process.exit(1);
}
const uri = pairingUri(info.remote, remoteToken(remoteTokenPath(paths)));
if (Bun.which("qrencode")) {
  Bun.spawnSync(["qrencode", "-t", "ansiutf8", uri], { stdout: "inherit", stderr: "inherit" });
}
process.stdout.write(`${uri}\n`);
