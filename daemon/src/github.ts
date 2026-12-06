// GitHub over the bus (github.call, docs/github.md): clients that are not on this machine, the
// phone, ask for issues and pull requests of a repository here. The work is the `neo-github`
// binary's (crates/github), which runs the user's `gh`; this starts it for one call, hands it
// the call on stdin and reads its one line of answer.
import { existsSync } from "node:fs";
import { join } from "node:path";
import type { GithubCall } from "@neoworks-dev/neo-protocol/types";
import { BadRequestError } from "./focus.ts";

/** `gh` goes over the network: a call gets this long. */
const TIMEOUT_MS = 30_000;

export type GithubRun = (call: GithubCall) => Promise<unknown>;

export interface GithubOptions {
  /** The binary to run. Default: NEO_GITHUB_BIN, else the repo's bin/neo-github, else PATH's. */
  bin?: string;
  env?: NodeJS.ProcessEnv;
  timeoutMs?: number;
}

/** Where `task build:github` puts the binary, as seen from the daemon's own files. */
const BUILT = join(import.meta.dir, "..", "..", "bin", "neo-github");

function binary(options: GithubOptions): string {
  if (options.bin !== undefined) return options.bin;
  const fromEnv = (options.env ?? process.env).NEO_GITHUB_BIN;
  if (fromEnv) return fromEnv;
  return existsSync(BUILT) ? BUILT : "neo-github";
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function createGithub(options: GithubOptions = {}): GithubRun {
  const timeoutMs = options.timeoutMs ?? TIMEOUT_MS;
  return async (call) => {
    const bin = binary(options);
    let proc: Bun.Subprocess<Blob, "pipe", "pipe">;
    try {
      proc = Bun.spawn([bin], {
        stdin: new Blob([JSON.stringify(call)]),
        stdout: "pipe",
        stderr: "pipe",
      });
    } catch {
      throw new BadRequestError(`GhFailed: ${bin} can't run here: \`task build:github\` builds it`);
    }
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      proc.kill();
    }, timeoutMs);
    try {
      const [out, err, code] = await Promise.all([
        new Response(proc.stdout).text(),
        new Response(proc.stderr).text(),
        proc.exited,
      ]);
      if (timedOut) {
        throw new BadRequestError(`GhFailed: GitHub took longer than ${timeoutMs / 1000} s`);
      }
      const line = out.trim().split("\n").pop() ?? "";
      let reply: unknown;
      try {
        reply = JSON.parse(line);
      } catch {
        const why = err.trim().split("\n")[0] || `exit ${code}`;
        throw new BadRequestError(`GhFailed: neo-github gave no answer: ${why}`);
      }
      if (isRecord(reply) && "ok" in reply) return reply.ok;
      if (isRecord(reply) && isRecord(reply.error)) {
        const { kind, message } = reply.error;
        throw new BadRequestError(`${String(kind)}: ${String(message)}`);
      }
      throw new BadRequestError("GhFailed: neo-github gave an answer that is neither ok nor error");
    } finally {
      clearTimeout(timer);
    }
  };
}
