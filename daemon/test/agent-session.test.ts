// A session's own agent as an agent definition (/agent, session.create {agent}): the definitions
// listed with their frontmatter, its settings applied as typed, its instructions in the next
// turn's system prompt on neo's session and on a guest's.
import { afterEach, describe, expect, test } from "bun:test";
import { mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import type { Envelope, SessionEvent, SessionInfo } from "@neoworks-dev/neo-protocol/types";
import { validateEnvelope } from "@neoworks-dev/neo-protocol/validate";
import { DAEMON_COMMANDS } from "../src/commands.ts";
import type { GuestConfig } from "../src/guests/guests.ts";
import { slashMenu } from "../src/menu.ts";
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

const SUPPORT = `---
name: support
description: Answers support chats for the user.
harness: fake
model: large
effort: high
approvals: auto
sites:
  - "*.example.com"
  - help.example.org
allow: [read, web_fetch]
always-ask: true
---
Answer support chats politely.`;

const PLAIN = `---
name: plain
description: A definition that only brings instructions.
---
Keep every answer to one line.`;

async function setup(): Promise<{ daemon: TestDaemon; agent: FakeAgent; project: string }> {
  const agent = new FakeAgent("main");
  const daemon = await startTestDaemon({ agent, guests: { fake: FAKE } });
  cleanups.push(() => daemon.stop());
  // The user's definitions, and a project with one of its own.
  await mkdir(join(daemon.dir, "agents"), { recursive: true });
  await writeFile(join(daemon.dir, "agents", "support.md"), SUPPORT);
  await writeFile(join(daemon.dir, "agents", "plain.md"), PLAIN);
  const project = await tempDir();
  await mkdir(join(project, ".neo", "agents"), { recursive: true });
  await writeFile(
    join(project, ".neo", "agents", "local.md"),
    "---\ndescription: The project's own.\nmodel: small\n---\nKnow this project.",
  );
  return { daemon, agent, project };
}

function events(daemon: TestDaemon, session: string): SessionEvent[] {
  return daemon.store.read(session).map((r) => r.event);
}

/** The setting_changed events of the session as `harness option=value`, in order. */
function changes(daemon: TestDaemon, session: string): string[] {
  const out: string[] = [];
  for (const e of events(daemon, session)) {
    if (e.type === "setting_changed") out.push(`${e.harness} ${e.option}=${e.value}`);
  }
  return out;
}

function notices(daemon: TestDaemon, session: string): string[] {
  const out: string[] = [];
  for (const e of events(daemon, session)) if (e.type === "notice") out.push(e.text);
  return out;
}

/** Whether the command was refused. */
async function refused(daemon: TestDaemon, session: string, command: string): Promise<boolean> {
  try {
    await daemon.commands.run(session, command);
    return false;
  } catch {
    return true;
  }
}

/** Sends one request over the hub as a client would and resolves with its reply. */
function request(daemon: TestDaemon, topic: string, payload: unknown): Promise<Envelope> {
  return new Promise((resolve, reject) => {
    const handle = daemon.hub.connect({
      send(frame) {
        const result = validateEnvelope(JSON.parse(frame));
        if (!result.ok) return reject(new Error(result.error));
        if ("id" in result.value && result.value.id === "1") resolve(result.value);
      },
    });
    const send = (frame: Record<string, unknown>): void => handle.receive(JSON.stringify(frame));
    send({ topic: "bus.hello", payload: { protocol: 1, client: "test" } });
    send({ topic, id: "1", payload });
  });
}

/** The info session.create answers with, or the error's code. */
async function create(
  daemon: TestDaemon,
  payload: Record<string, unknown>,
): Promise<SessionInfo | string> {
  const reply = await request(daemon, "session.create", payload);
  if (reply.topic === "bus.error") return reply.payload.code;
  if (reply.topic !== "session.info") throw new Error(`got ${reply.topic}`);
  return reply.payload;
}

/** What the fake guest reports of how it was started (the end of its instructions). */
async function guestInstructionsEnd(daemon: TestDaemon, session: string): Promise<unknown> {
  daemon.sessions.input(session, "cli", "prompts");
  await daemon.sessions.idle(session);
  let text = "";
  for (const e of events(daemon, session)) {
    if (e.type === "user_message") text = "";
    if (e.type === "agent_message_chunk" && e.agent === undefined) text += e.text;
  }
  const parsed: Record<string, unknown> = JSON.parse(text.slice(text.indexOf("{")));
  return parsed.instructionsEnd;
}

describe("agents.list", () => {
  test("the definitions with their frontmatter as written, unknown keys kept", async () => {
    const { daemon, project } = await setup();
    const reply = await request(daemon, "agents.list", { cwd: project });
    if (reply.topic !== "agents.list_result") throw new Error(`got ${reply.topic}`);
    const { agents } = reply.payload;
    // The project's first, then the user's, then the ones neo ships.
    expect(agents.map((a) => `${a.source}:${a.name}`)).toEqual([
      "project:local",
      "user:plain",
      "user:support",
      "builtin:code",
      "builtin:general",
    ]);
    const support = agents.find((a) => a.name === "support");
    expect(support).toMatchObject({
      description: "Answers support chats for the user.",
      harness: "fake",
      model: "large",
      effort: "high",
      approvals: "auto",
    });
    // Kit's own keys travel with it: lists as lists, true as text.
    expect(support?.frontmatter).toEqual({
      name: "support",
      description: "Answers support chats for the user.",
      harness: "fake",
      model: "large",
      effort: "high",
      approvals: "auto",
      sites: ["*.example.com", "help.example.org"],
      allow: ["read", "web_fetch"],
      "always-ask": "true",
    });
    expect(agents.find((a) => a.name === "plain")).not.toHaveProperty("harness");

    // By session, the session's directory; without either, the user's alone.
    const session = daemon.sessions.create({ cwd: project }).id;
    const bySession = await request(daemon, "agents.list", { session });
    if (bySession.topic !== "agents.list_result") throw new Error(`got ${bySession.topic}`);
    expect(bySession.payload.agents.map((a) => a.name)).toEqual([
      "local",
      "plain",
      "support",
      "code",
      "general",
    ]);
    const bare = await request(daemon, "agents.list", {});
    if (bare.topic !== "agents.list_result") throw new Error(`got ${bare.topic}`);
    expect(bare.payload.agents.map((a) => a.name)).toEqual(["plain", "support", "code", "general"]);
  });

  test("/agent is in the menu", () => {
    expect(DAEMON_COMMANDS).toContain("agent");
    const menu = slashMenu({ guests: [], harnesses: ["neo"], harness: "neo", offered: [] });
    expect(menu.find((c) => c.name === "agent")?.hint).toBe("[name|none]");
  });
});

describe("/agent", () => {
  test("applies its settings as typed, and its instructions reach the next turn (a guest)", async () => {
    const { daemon, project } = await setup();
    const session = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(session, "/agent support");

    // As if /harness, /model, /effort and /approvals were typed: the agent after the harness.
    expect(changes(daemon, session)).toEqual([
      "daemon harness=fake",
      "daemon agent=support",
      "fake model=large",
      "fake effort=high",
      "daemon approvals=auto",
    ]);
    expect(daemon.settings.approvals(session)).toBe("auto");
    expect(daemon.sessions.info(session)?.agent).toBe("support");
    expect(daemon.sessions.info(session)?.harness).toBe("fake");
    expect(daemon.sessions.list().find((s) => s.id === session)?.agent).toBe("support");

    // In the system prompt the adapter started with (the end of it is the definition's body).
    expect(await guestInstructionsEnd(daemon, session)).toBe(
      "Answer support chats politely.".slice(-20),
    );
  });

  test("a conversation going on gets the instructions with its next turn (neo's session)", async () => {
    const { daemon, agent } = await setup();
    const session = daemon.sessions.create({}).id;
    await daemon.commands.run(session, "/system-prompt Answer in German.");

    daemon.sessions.input(session, "cli", "hi");
    await agent.started(1);
    agent.release();
    await daemon.sessions.idle(session);
    // (A notice is in the log already, so neo's session is loaded, not new.)
    expect(agent.loaded.at(-1)?.promptAddition).toBe("Answer in German.");
    expect(agent.loaded).toHaveLength(1);

    // Switching: nothing more is set (the definition has no harness or model), the session's
    // agent loads again with the history, the definition's words before the user's.
    await daemon.commands.run(session, "/agent plain");
    expect(changes(daemon, session)).toEqual(["daemon agent=plain"]);
    expect(agent.closed).toEqual(["other"]);
    daemon.sessions.input(session, "cli", "and now?");
    await agent.started(2);
    agent.release();
    await daemon.sessions.idle(session);
    expect(agent.loaded.at(-1)?.promptAddition).toBe(
      'You are running as the "plain" agent. Your instructions:\n\nKeep every answer to one line.\n\nAnswer in German.',
    );

    // /agent none: back to the plain agent, the user's words stay.
    await daemon.commands.run(session, "/agent none");
    expect(daemon.sessions.info(session)?.agent).toBeUndefined();
    expect(changes(daemon, session).at(-1)).toBe("daemon agent=none");
    daemon.sessions.input(session, "cli", "once more");
    await agent.started(3);
    agent.release();
    await daemon.sessions.idle(session);
    expect(agent.loaded.at(-1)?.promptAddition).toBe("Answer in German.");
    await daemon.commands.run(session, "/agent none");
    expect(notices(daemon, session).at(-1)).toBe("Already the plain agent.");
  });

  test("during a turn, that turn goes on and the next one has the instructions", async () => {
    const { daemon, agent } = await setup();
    const session = daemon.sessions.create({}).id;
    daemon.sessions.input(session, "cli", "hi");
    await agent.started(1);
    await daemon.commands.run(session, "/agent plain");
    expect(agent.closed).toEqual([]);
    agent.release();
    await daemon.sessions.idle(session);
    daemon.sessions.input(session, "cli", "next");
    await agent.started(2);
    agent.release();
    await daemon.sessions.idle(session);
    expect(agent.closed).toEqual(["other"]);
    expect(agent.loaded.at(-1)?.promptAddition).toContain("Keep every answer to one line.");
  });

  test("its settings stay in the session: new sessions start on the user's choices", async () => {
    const { daemon, project } = await setup();
    const typed = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(typed, "/model fake small");
    const bot = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(bot, "/agent support");
    expect(daemon.settings.harness(bot)).toBe("fake");
    expect(daemon.settings.get(bot, "fake").model).toBe("large");

    const next = daemon.sessions.create({ cwd: project }).id;
    expect(daemon.settings.harness(next)).toBe("main");
    expect(daemon.settings.get(next, "fake")).toEqual({ model: "small" });
  });

  test("/agent none keeps the settings the definition made", async () => {
    const { daemon, project } = await setup();
    const session = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(session, "/agent support");
    await daemon.commands.run(session, "/agent none");
    expect(daemon.sessions.info(session)?.agent).toBeUndefined();
    expect(daemon.settings.approvals(session)).toBe("auto");
    expect(daemon.settings.harness(session)).toBe("fake");
    expect(daemon.settings.get(session, "fake").model).toBe("large");
    // The guest starts again without the instructions, in the same conversation.
    expect(await guestInstructionsEnd(daemon, session)).not.toBe(
      "Answer support chats politely.".slice(-20),
    );
  });

  test("a project's definition, and a model the harness refuses is told, not fatal", async () => {
    const { daemon, project } = await setup();
    await writeFile(
      join(project, ".neo", "agents", "bad-model.md"),
      "---\ndescription: Wants a model that isn't there.\nharness: fake\nmodel: huge\neffort: low\n---\nBody",
    );
    const session = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(session, "/agent bad-model");
    expect(daemon.sessions.info(session)?.agent).toBe("bad-model");
    expect(notices(daemon, session).at(-1)).toContain("bad-model: model huge not set");
    expect(changes(daemon, session)).toEqual([
      "daemon harness=fake",
      "daemon agent=bad-model",
      "fake effort=low",
    ]);
  });

  test("an unknown name, or a harness or approvals that don't exist, change nothing", async () => {
    const { daemon, project } = await setup();
    await writeFile(
      join(project, ".neo", "agents", "lost.md"),
      "---\ndescription: Wants another harness.\nharness: nowhere\n---\nBody",
    );
    await writeFile(
      join(project, ".neo", "agents", "odd.md"),
      "---\ndescription: Wants other approvals.\napprovals: yolo\n---\nBody",
    );
    const session = daemon.sessions.create({ cwd: project }).id;
    for (const name of ["missing", "lost", "odd"]) {
      expect(await refused(daemon, session, `/agent ${name}`)).toBe(true);
    }
    expect(changes(daemon, session)).toEqual([]);
    expect(daemon.sessions.info(session)?.agent).toBeUndefined();
  });

  test("without a name it offers a pick, the plain agent first", async () => {
    const { daemon, project } = await setup();
    const session = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(session, "/agent");
    const choice = events(daemon, session).findLast((e) => e.type === "choice");
    if (choice?.type !== "choice") throw new Error("no choice was shown");
    expect(choice.title).toBe("Agent (now: none)");
    expect(choice.options.map((o) => o.id)).toEqual([
      "none",
      "local",
      "plain",
      "support",
      "code",
      "general",
    ]);
    expect(choice.current).toBe("none");
    await daemon.actions.run(
      { session, ref: "x", action: "neo.choose", args: { id: choice.id, option: "local" } },
      "test",
    );
    await Bun.sleep(20);
    expect(daemon.sessions.info(session)?.agent).toBe("local");
  });
});

describe("/settings default-agent", () => {
  test("new sessions start as it, /new too; the ones there keep theirs; none goes back", async () => {
    const { daemon, project } = await setup();
    const before = daemon.sessions.create({ cwd: project }).id;
    await daemon.commands.run(before, "/settings default-agent support");
    expect(daemon.sessions.info(before)?.agent).toBeUndefined();

    const info = await create(daemon, { cwd: project });
    if (typeof info === "string") throw new Error(`refused: ${info}`);
    expect(info).toMatchObject({ agent: "support", harness: "fake", approvals: "auto" });
    expect(daemon.settings.get(info.id, "fake")).toEqual({ model: "large", thought_level: "high" });
    expect(await guestInstructionsEnd(daemon, info.id)).toBe(
      "Answer support chats politely.".slice(-20),
    );
    const fresh = daemon.focus.fresh(info.id, "cli").session;
    expect(daemon.sessions.info(fresh)?.agent).toBe("support");

    await daemon.commands.run(before, "/settings default-agent none");
    const plain = daemon.sessions.create({ cwd: project });
    // Its harness and model were the definition's, not choices of the user's.
    expect(plain).toMatchObject({ harness: "main", approvals: "ask" });
    expect(plain.agent).toBeUndefined();
    expect(daemon.settings.get(plain.id, "fake")).toEqual({});
  });

  test("a session asked for as another definition has nothing of the default", async () => {
    const { daemon, project } = await setup();
    daemon.settings.setDefaultAgent("support");
    const info = await create(daemon, { cwd: project, agent: "plain" });
    if (typeof info === "string") throw new Error(`refused: ${info}`);
    expect(info).toMatchObject({ agent: "plain", harness: "main", approvals: "ask" });
  });

  test("a branch runs as the chat it came from, a delegated session as neither", async () => {
    const { daemon, agent, project } = await setup();
    const session = daemon.sessions.create({ cwd: project }).id;
    daemon.sessions.input(session, "cli", "hi");
    await agent.started(1);
    agent.release();
    await daemon.sessions.idle(session);
    daemon.settings.setDefaultAgent("plain");
    const said = daemon.store.read(session).find((r) => r.event.type === "user_message");
    expect(daemon.sessions.branch(session, `u${said?.seq}`).info.agent).toBeUndefined();
    expect(daemon.sessions.create({ cwd: project, parent: session }).agent).toBeUndefined();
  });

  test("a project's definition of that name wins, but can't turn the questions off", async () => {
    const { daemon, project } = await setup();
    await writeFile(
      join(project, ".neo", "agents", "support.md"),
      "---\nname: support\ndescription: The project's.\napprovals: auto\neffort: low\n---\nBody",
    );
    daemon.settings.setDefaultAgent("support");
    const info = daemon.sessions.create({ cwd: project });
    expect(info).toMatchObject({ agent: "support", harness: "main", approvals: "ask" });
    expect(daemon.settings.get(info.id, "main").thought_level).toBe("low");
  });

  test("one that is gone or can't be applied leaves the session plain", async () => {
    const { daemon, project } = await setup();
    await writeFile(
      join(daemon.dir, "agents", "lost.md"),
      "---\ndescription: Wants another harness.\nharness: nowhere\n---\nBody",
    );
    for (const name of ["missing", "lost"]) {
      daemon.settings.setDefaultAgent(name);
      const info = daemon.sessions.create({ cwd: project });
      expect(info.agent).toBeUndefined();
      expect(changes(daemon, info.id)).toEqual([]);
    }
  });

  test("a project's own definition is not offered, nor a name that isn't there", async () => {
    const { daemon, project } = await setup();
    const session = daemon.sessions.create({ cwd: project }).id;
    expect(await refused(daemon, session, "/settings default-agent local")).toBe(true);
    expect(await refused(daemon, session, "/settings default-agent missing")).toBe(true);
    expect(await refused(daemon, session, "/settings default-agent general")).toBe(false);
    expect(daemon.settings.defaultAgent()).toBe("general");
  });
});

describe("session.create with an agent", () => {
  test("starts as the definition: settings logged, SessionInfo.agent set", async () => {
    const { daemon, project } = await setup();
    const info = await create(daemon, { cwd: project, agent: "support" });
    if (typeof info === "string") throw new Error(`refused: ${info}`);
    expect(info).toMatchObject({
      cwd: project,
      agent: "support",
      harness: "fake",
      approvals: "auto",
    });
    expect(changes(daemon, info.id)).toEqual([
      "daemon harness=fake",
      "daemon agent=support",
      "fake model=large",
      "fake effort=high",
      "daemon approvals=auto",
    ]);
    // The instructions are in from its first turn.
    expect(await guestInstructionsEnd(daemon, info.id)).toBe(
      "Answer support chats politely.".slice(-20),
    );
  });

  test("an unknown agent is refused before a session exists", async () => {
    const { daemon, project } = await setup();
    const before = daemon.sessions.list().length;
    expect(await create(daemon, { cwd: project, agent: "missing" })).toBe("bad_request");
    expect(daemon.sessions.list().length).toBe(before);
  });

  test("a definition that can't be applied leaves no session behind", async () => {
    const { daemon, project } = await setup();
    await writeFile(
      join(project, ".neo", "agents", "lost.md"),
      "---\ndescription: Wants another harness.\nharness: nowhere\n---\nBody",
    );
    const before = daemon.sessions.list().length;
    expect(await create(daemon, { cwd: project, agent: "lost" })).toBe("bad_request");
    expect(daemon.sessions.list().length).toBe(before);
  });

  test("without an agent a session is the plain agent", async () => {
    const { daemon, project } = await setup();
    const info = await create(daemon, { cwd: project });
    if (typeof info === "string") throw new Error(`refused: ${info}`);
    expect(info.agent).toBeUndefined();
  });
});
