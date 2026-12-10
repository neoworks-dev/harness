// A guest's permission mode is neo's (modes.ts): Claude Code runs in default and Codex in
// read-only whatever they start in, /mode offers only what isn't about permissions, and a mode
// the adapter switches to by itself is set back.
import { afterEach, describe, expect, test } from "bun:test";
import { join } from "node:path";
import type { SessionEvent } from "@neoworks-dev/neo-protocol/types";
import type { GuestConfig } from "../src/guests/guests.ts";
import { startTestDaemon, type TestDaemon } from "../src/testing.ts";
import { FakeAgent } from "./fake-agent.ts";

const cleanups: (() => Promise<void> | void)[] = [];
afterEach(async () => {
  for (const cleanup of cleanups.splice(0).reverse()) await cleanup();
});

const CLAUDE_MODES = "auto,default,acceptEdits,plan,bypassPermissions,dontAsk";
const CODEX_MODES = "agent,read-only,workspace-write,agent-full-access";

async function setup(
  adapter: GuestConfig["adapter"],
  modes: string,
): Promise<{ daemon: TestDaemon; session: string }> {
  const guest: GuestConfig = {
    title: "Fake",
    command: ["bun", join(import.meta.dir, "fake-acp-agent.ts")],
    permissions: "ask",
    env: { FAKE_ACP_MODES: modes },
  };
  if (adapter !== undefined) guest.adapter = adapter;
  const daemon = await startTestDaemon({ agent: new FakeAgent("main"), guests: { fake: guest } });
  cleanups.push(() => daemon.stop());
  const session = daemon.sessions.create({}).id;
  return { daemon, session };
}

function events(daemon: TestDaemon, session: string): SessionEvent[] {
  return daemon.store.read(session).map((r) => r.event);
}

/** Runs a turn on the guest and returns what it said. */
async function turn(daemon: TestDaemon, session: string, task: string): Promise<string> {
  daemon.sessions.input(session, "cli", task);
  await daemon.sessions.idle(session);
  let text = "";
  for (const e of events(daemon, session)) {
    if (e.type === "user_message") text = "";
    if (e.type === "agent_message_chunk" && e.agent === undefined) text += e.text;
  }
  return text;
}

/** The mode the guest is in, by its own `config` report. */
async function mode(daemon: TestDaemon, session: string): Promise<unknown> {
  const text = await turn(daemon, session, "config");
  const report: { config: Record<string, unknown> } = JSON.parse(text.slice(text.indexOf("{")));
  return report.config.mode;
}

function modeSettings(daemon: TestDaemon, session: string): string[] {
  const out: string[] = [];
  for (const e of events(daemon, session)) {
    if (e.type === "setting_changed" && e.option === "mode") out.push(e.value);
  }
  return out;
}

async function refused(daemon: TestDaemon, session: string, command: string): Promise<boolean> {
  try {
    await daemon.commands.run(session, command);
    return false;
  } catch {
    return true;
  }
}

describe("guest modes", () => {
  test("Claude Code runs in default, whatever it starts in", async () => {
    const { daemon, session } = await setup("claude", CLAUDE_MODES);
    await daemon.commands.run(session, "/harness fake");
    expect(await mode(daemon, session)).toBe("default");
  });

  test("/mode offers plan and default only; the others are refused", async () => {
    const { daemon, session } = await setup("claude", CLAUDE_MODES);
    await daemon.commands.run(session, "/harness fake");
    const options = await daemon.guests.configOptions(session, "fake");
    const shown = options.find((o) => o.category === "mode")?.values.map((v) => v.value);
    expect(shown).toEqual(["default", "plan"]);
    for (const value of ["auto", "acceptEdits", "bypassPermissions", "dontAsk"]) {
      expect(await refused(daemon, session, `/mode fake ${value}`)).toBe(true);
    }
    await daemon.commands.run(session, "/mode fake plan");
    expect(await mode(daemon, session)).toBe("plan");
  });

  test("a mode chosen before the lock is not applied", async () => {
    const { daemon, session } = await setup("claude", CLAUDE_MODES);
    daemon.store.append(session, {
      type: "setting_changed",
      harness: "fake",
      option: "mode",
      value: "bypassPermissions",
    });
    await daemon.commands.run(session, "/harness fake");
    expect(await mode(daemon, session)).toBe("default");
  });

  test("a mode the adapter switches to by itself is set back, and logged", async () => {
    const { daemon, session } = await setup("claude", CLAUDE_MODES);
    await daemon.commands.run(session, "/harness fake");
    await daemon.commands.run(session, "/mode fake plan");
    await turn(daemon, session, "switch acceptEdits");
    expect(await mode(daemon, session)).toBe("default");
    expect(modeSettings(daemon, session)).toEqual(["plan", "default"]);
  });

  test("Codex runs in read-only and has no /mode", async () => {
    const { daemon, session } = await setup("codex", CODEX_MODES);
    await daemon.commands.run(session, "/harness fake");
    expect(await mode(daemon, session)).toBe("read-only");
    const options = await daemon.guests.configOptions(session, "fake");
    expect(options.some((o) => o.category === "mode")).toBe(false);
    expect(await refused(daemon, session, "/mode fake agent-full-access")).toBe(true);
  });

  test("an adapter neo doesn't know keeps its modes", async () => {
    const { daemon, session } = await setup(undefined, CLAUDE_MODES);
    await daemon.commands.run(session, "/harness fake");
    // Never set: it stays in its own first mode.
    expect(await mode(daemon, session)).toBeUndefined();
    await daemon.commands.run(session, "/mode fake bypassPermissions");
    expect(await mode(daemon, session)).toBe("bypassPermissions");
  });
});
