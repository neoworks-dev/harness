import { afterEach, expect, test } from "bun:test";
import { chmodSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Envelope } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { createGithub, type GithubOptions } from "../src/github.ts";
import { Hub } from "../src/hub.ts";
import { silentLogger } from "../src/log.ts";
import { SessionManager } from "../src/sessions.ts";
import { SessionStore } from "../src/store.ts";
import { FakeAgent } from "./fake-agent.ts";

const cleanups: (() => void)[] = [];
afterEach(() => {
  for (const cleanup of cleanups.splice(0)) cleanup();
});

/** A stand-in for the neo-github binary: a shell script that is given the call on stdin. */
function script(body: string): string {
  const path = join(mkdtempSync(join(tmpdir(), "neo-github-")), "neo-github");
  writeFileSync(path, `#!/bin/sh\n${body}\n`);
  chmodSync(path, 0o755);
  return path;
}

/** Answers `labels` with a failure, anything else with the call it was given. */
const FAKE = script(`input=$(cat)
case "$input" in
  *'"command":"labels"'*) echo '{"error":{"kind":"NotAuth","message":"gh is not logged in"}}' ;;
  *) echo "{\\"ok\\":{\\"got\\":$input}}" ;;
esac`);

function connect(options: GithubOptions): {
  send(envelope: Record<string, unknown>): void;
  reply(id: string): Promise<Envelope>;
} {
  const store = new SessionStore(":memory:");
  const sessions = new SessionManager(store, new FakeAgent(), {
    defaultCwd: "/tmp",
    log: silentLogger,
  });
  const hub = new Hub(store, sessions, { version: "test", pid: 1, startedAt: 0 }, silentLogger, {
    github: createGithub(options),
  });
  cleanups.push(() => hub.close());
  const received: Envelope[] = [];
  const waiting: (() => void)[] = [];
  const handle = hub.connect({
    send(frame) {
      const result = validateEnvelope(JSON.parse(frame));
      if (!result.ok) throw new Error(`invalid frame: ${result.error}\n${frame}`);
      received.push(result.value);
      for (const wake of waiting.splice(0)) wake();
    },
  });
  const send = (envelope: Record<string, unknown>): void =>
    handle.receive(JSON.stringify(envelope));
  send({ topic: "bus.hello", payload: { protocol: 1, client: "test" } });
  return {
    send,
    async reply(id) {
      for (;;) {
        const found = received.find((e) => "id" in e && e.id === id);
        if (found) return found;
        await new Promise<void>((resolve) => waiting.push(resolve));
      }
    },
  };
}

test("github.call runs the binary and answers github.result with its value", async () => {
  const client = connect({ bin: FAKE });
  client.send({
    topic: "github.call",
    id: "1",
    payload: { cwd: "/home/me/site", command: "issue", args: { repo: "acme/site", number: 12 } },
  });
  const reply = await client.reply("1");
  expect(reply).toEqual({
    topic: "github.result",
    id: "1",
    payload: {
      value: {
        got: {
          cwd: "/home/me/site",
          command: "issue",
          args: { repo: "acme/site", number: 12 },
        },
      },
    },
  });
});

test("a failure of the binary is a bad_request that starts with its kind", async () => {
  const client = connect({ bin: FAKE });
  client.send({
    topic: "github.call",
    id: "2",
    payload: { cwd: "/w", command: "labels", args: { repo: "acme/site" } },
  });
  const reply = await client.reply("2");
  expect(reply).toEqual({
    topic: "bus.error",
    id: "2",
    payload: { code: "bad_request", message: "NotAuth: gh is not logged in" },
  });
});

test("the binary comes from NEO_GITHUB_BIN when no path is given", async () => {
  const client = connect({ env: { NEO_GITHUB_BIN: FAKE } });
  client.send({ topic: "github.call", id: "3", payload: { cwd: "/w", command: "repo" } });
  const reply = await client.reply("3");
  expect(reply.topic).toBe("github.result");
});

test("a binary that gives no answer, is missing, or takes too long fails the call", async () => {
  const silent = connect({ bin: script("echo broken >&2; exit 3") });
  silent.send({ topic: "github.call", id: "4", payload: { cwd: "/w", command: "repo" } });
  const noAnswer = await silent.reply("4");
  expect(noAnswer.topic).toBe("bus.error");
  expect(JSON.stringify(noAnswer)).toContain("broken");

  const missing = connect({ bin: "/nonexistent/neo-github" });
  missing.send({ topic: "github.call", id: "5", payload: { cwd: "/w", command: "repo" } });
  const notRun = await missing.reply("5");
  expect(notRun).toMatchObject({ topic: "bus.error", payload: { code: "bad_request" } });

  const slow = connect({ bin: script("exec sleep 5"), timeoutMs: 100 });
  slow.send({ topic: "github.call", id: "6", payload: { cwd: "/w", command: "repo" } });
  const late = await slow.reply("6");
  expect(late).toMatchObject({ topic: "bus.error", payload: { code: "bad_request" } });
});

test("github.result is for the daemon to send", async () => {
  const client = connect({ bin: FAKE });
  client.send({ topic: "github.result", id: "7", payload: { value: null } });
  const reply = await client.reply("7");
  expect(reply).toMatchObject({ topic: "bus.error", payload: { code: "bad_request" } });
});
