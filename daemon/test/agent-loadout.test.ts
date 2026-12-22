// What a session's agent definition loads (/agent): tools, plugins, work and "Show, don't
// tell.", for the session's own agent only; and the definitions neo ships.
import { afterEach, describe, expect, test } from "bun:test";
import { mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import type { NewSessionParams } from "@neoworks-dev/neo-protocol/agent";
import { BadRequestError } from "../src/focus.ts";
import type { GuestConfig } from "../src/guests/guests.ts";
import { startTestDaemon, type TestDaemon } from "../src/testing.ts";
import { FakeAgent } from "./fake-agent.ts";
import { tempDir } from "./helpers.ts";

const cleanups: (() => Promise<void> | void)[] = [];
afterEach(async () => {
  for (const cleanup of cleanups.splice(0).reverse()) await cleanup();
});

const FAKE: GuestConfig = {
  title: "Fake",
  command: ["bun", join(import.meta.dir, "fake-acp-agent.ts")],
  permissions: "ask",
  adapter: "claude",
};

const BUILTIN_DISALLOWED = ["Workflow", "ScheduleWakeup", "ListAgents", "ReportFindings"];

const LOADOUT = `---
description: Loads less.
disallowedTools: Agent, Bash
plugins:
  - -noisy@market
  - useful@market
work: computer
show-dont-tell: off
---
Body`;

interface Given {
  disallowed?: string[];
  enabledPlugins?: Record<string, boolean>;
}

async function setup(): Promise<{ daemon: TestDaemon; agent: FakeAgent; project: string }> {
  const agent = new FakeAgent("main");
  const daemon = await startTestDaemon({ agent, guests: { fake: FAKE } });
  cleanups.push(() => daemon.stop());
  const project = await tempDir();
  await define(project, "loadout", LOADOUT);
  return { daemon, agent, project };
}

async function define(project: string, name: string, text: string): Promise<void> {
  await mkdir(join(project, ".neo", "agents"), { recursive: true });
  await writeFile(join(project, ".neo", "agents", `${name}.md`), text);
}

/** Sends `text` and returns what the guest said of it, the thought (its prompt) included. */
async function guestTurn(daemon: TestDaemon, session: string, text: string): Promise<string> {
  const from = daemon.store.read(session).length;
  daemon.sessions.input(session, "cli", text);
  await daemon.sessions.idle(session);
  let out = "";
  for (const { event } of daemon.store.read(session).slice(from)) {
    if (event.type === "agent_message_chunk" || event.type === "agent_thought_chunk") {
      out += event.text;
    }
  }
  return out;
}

/** How the guest was started (or resumed). */
async function given(daemon: TestDaemon, session: string): Promise<Given> {
  const text = await guestTurn(daemon, session, "config");
  const parsed: Given = JSON.parse(text.slice(text.indexOf('{"instructions"')));
  return parsed;
}

interface OwnTurn {
  /** What the agent session it ran on was made with. */
  params: NewSessionParams | undefined;
  /** What it was told of "Show, don't tell.". */
  told: boolean[];
}

/** Runs a turn of the daemon's own agent. */
async function ownTurn(daemon: TestDaemon, agent: FakeAgent, session: string): Promise<OwnTurn> {
  daemon.sessions.input(session, "cli", "hi");
  await agent.started(agent.prompts.length + 1);
  agent.release();
  await daemon.sessions.idle(session);
  const told: boolean[] = [];
  for (const event of agent.prompts.at(-1)?.pendingEvents ?? []) {
    if (event.type === "show_dont_tell") told.push(event.on);
  }
  // Created first; loaded again (with its history) after that.
  const made = [...agent.created, ...agent.loaded];
  return { params: made.findLast((p) => p.sessionId === session), told };
}

describe("Claude Code as the session's own agent", () => {
  test("gets the definition's tools and plugins on top of its own, until /agent none", async () => {
    const { daemon, project } = await setup();
    const session = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(session, "/harness fake");
    const plain = await given(daemon, session);
    expect(plain.enabledPlugins).toBeUndefined();

    await daemon.commands.run(session, "/agent loadout");
    const loaded = await given(daemon, session);
    const before = plain.disallowed ?? [];
    expect(loaded.disallowed).toEqual([...new Set([...before, "Agent", "Bash"])]);
    expect(loaded.enabledPlugins).toEqual({ "noisy@market": false, "useful@market": true });

    await daemon.commands.run(session, "/agent none");
    expect(await given(daemon, session)).toEqual(plain);
  });

  test("delegated to, it gets none of them", async () => {
    const { daemon, project } = await setup();
    const session = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(session, "/agent loadout");
    const result = await daemon.guests.run(session, "fake", "config", { emit: () => {} });
    const delegated: Given = JSON.parse(result.text);
    expect(delegated.disallowed ?? []).not.toContain("Bash");
    expect(delegated.enabledPlugins).toBeUndefined();
  });

  test("a resumed conversation hears when the definition changes Show, don't tell.", async () => {
    const { daemon, project } = await setup();
    const session = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(session, "/harness fake");
    await daemon.commands.run(session, "/settings show-dont-tell on");
    expect(await guestTurn(daemon, session, "hi")).toContain('<show-dont-tell on="true">');

    await daemon.commands.run(session, "/agent loadout");
    expect(await guestTurn(daemon, session, "hi")).toContain('<show-dont-tell on="false">');

    await daemon.commands.run(session, "/agent none");
    expect(await guestTurn(daemon, session, "hi")).toContain('<show-dont-tell on="true">');
  });
});

describe("the daemon's own agent", () => {
  test("gets the definition's work, tools and Show, don't tell., until /agent none", async () => {
    const { daemon, agent, project } = await setup();
    await daemon.commands.run(daemon.sessions.create({}).id, "/settings show-dont-tell on");
    const session = daemon.sessions.create({ cwd: project }).id;
    const plain = await ownTurn(daemon, agent, session);
    expect(plain.params?.work).toBeUndefined();
    expect(plain.params?.disallowedTools).toBeUndefined();
    expect(plain.told).toEqual([true]);

    await daemon.commands.run(session, "/agent loadout");
    const loaded = await ownTurn(daemon, agent, session);
    expect(loaded.params?.work).toBe("computer");
    expect(loaded.params?.disallowedTools).toEqual(["Agent", "Bash"]);
    expect(loaded.told).toEqual([false]);

    await daemon.commands.run(session, "/agent none");
    const after = await ownTurn(daemon, agent, session);
    expect(after.params?.work).toBeUndefined();
    expect(after.params?.disallowedTools).toBeUndefined();
    expect(after.told).toEqual([true]);
  });

  test("a value that means nothing is refused before anything changes", async () => {
    const { daemon, project } = await setup();
    const bad = ["work: play", "show-dont-tell: maybe", "plugins: no-marketplace"];
    const session = daemon.sessions.create({ cwd: project }).id;
    for (const [i, line] of bad.entries()) {
      await define(project, `bad${i}`, `---\ndescription: Bad.\nharness: fake\n${line}\n---\nBody`);
      const refused = await daemon.commands.run(session, `/agent bad${i}`)?.catch((e) => e);
      expect(refused).toBeInstanceOf(BadRequestError);
    }
    expect(daemon.sessions.info(session)?.agent).toBeUndefined();
    expect(daemon.settings.harness(session)).toBe("main");
  });
});

describe("the shipped definitions", () => {
  test("general and code keep the shell and the user's choices", async () => {
    const { daemon, agent } = await setup();
    await daemon.commands.run(daemon.sessions.create({}).id, "/settings work computer");
    for (const name of ["general", "code"]) {
      const session = daemon.sessions.create({}).id;
      await daemon.commands.run(session, `/agent ${name}`);
      const { params } = await ownTurn(daemon, agent, session);
      expect(params?.work).toBe("coding");
      expect(params?.disallowedTools).toEqual(BUILTIN_DISALLOWED);
      expect(daemon.settings.harness(session)).toBe("main");
      expect(daemon.settings.get(session, "main")).toEqual({});
    }
  });

  test("a definition of the same name wins over a shipped one", async () => {
    const { daemon, agent, project } = await setup();
    await define(project, "code", "---\ndescription: Mine.\n---\nBody");
    const session = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(session, "/agent code");
    const { params } = await ownTurn(daemon, agent, session);
    expect(params?.disallowedTools).toBeUndefined();
  });
});
