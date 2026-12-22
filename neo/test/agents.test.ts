import { expect, test } from "bun:test";
import {
  agentInfo,
  agentModel,
  agentPrompt,
  agentsPrompt,
  sessionToolFilter,
  shellIsForLooking,
  toolFilter,
  type AgentDefinition,
} from "../src/agents.ts";
import { createNeoAgent } from "../src/neo-agent.ts";
import { fakeModel, reply, TEST_NEO } from "./fake-model.ts";
import { errorMessage, tempDir } from "./helpers.ts";

function definition(extra: Partial<AgentDefinition> = {}): AgentDefinition {
  return {
    name: "x",
    description: "d",
    prompt: "p",
    source: "project",
    path: "/x.md",
    ...extra,
  };
}

test("model: Claude Code's names are the session's model, anything else is a neo setting", () => {
  for (const model of ["sonnet", "Opus", "haiku", "inherit", "claude-sonnet-4-5", "default"]) {
    expect(agentModel(definition({ model }))).toBeUndefined();
  }
  expect(agentModel(definition())).toBeUndefined();
  expect(agentModel(definition({ model: "openrouter/deepseek/deepseek-v4-flash" }))).toBe(
    "openrouter/deepseek/deepseek-v4-flash",
  );
  expect(agentInfo(definition({ model: "deepseek/deepseek-flash" }))).toEqual({
    name: "x",
    description: "d",
    source: "project",
    model: "deepseek/deepseek-flash",
  });
});

test("tools: Claude Code's names allow neo's tools; none listed means all", () => {
  const all = toolFilter(definition());
  expect(["bash", "read", "write", "edit", "delegate", "skill"].every(all)).toBe(true);

  const reviewer = toolFilter(definition({ tools: ["Read", "Grep", "Bash"] }));
  expect(["read", "bash"].every(reviewer)).toBe(true);
  expect(["write", "edit", "web_fetch"].some(reviewer)).toBe(false);

  const editor = toolFilter(definition({ tools: ["Edit"] }));
  expect(editor("edit") && editor("read")).toBe(true);
  expect(editor("bash")).toBe(false);

  const denied = toolFilter(definition({ disallowedTools: ["Write", "Edit", "Grep"] }));
  expect(denied("write")).toBe(false);
  expect(denied("edit")).toBe(false);
  expect(denied("read")).toBe(true);
  // Grep is bash only for looking; denying it doesn't take bash away.
  expect(denied("bash")).toBe(true);
});

test("a session loses the tools its definition disallows, and none of its connectors", async () => {
  const model = fakeModel([reply("main")]);
  const agent = createNeoAgent({ ...TEST_NEO, streamFn: model.streamFn });
  const session = await agent.newSession({
    sessionId: "m",
    cwd: await tempDir(),
    mcpServers: [],
    disallowedTools: ["Bash", "Workflow", "mcp__github__delete"],
  });
  await session.prompt({ text: "hi", app: "cli", pendingEvents: [], onUpdate: () => {} });
  const tools = model.tools[0] ?? [];
  expect(tools).not.toContain("bash");
  expect(tools).toContain("write");

  const filter = sessionToolFilter(["mcp__github__delete"]);
  expect(filter("tools_search") && filter("tools_call")).toBe(true);
});

test("an agent whose shell is for searching is told not to change anything with it", () => {
  const reader = definition({ tools: ["Read", "Grep", "Glob"] });
  expect(shellIsForLooking(reader)).toBe(true);
  expect(shellIsForLooking(definition({ tools: ["Read", "Bash"] }))).toBe(false);
  expect(shellIsForLooking(definition({ tools: ["Read"] }))).toBe(false);
  expect(shellIsForLooking(definition())).toBe(false);
  expect(agentPrompt("BASE", reader)).toContain("Do not use it to change anything");
  expect(agentPrompt("BASE", definition({ prompt: "Be brief." }))).toBe(
    'BASE\n\nYou are the "x" agent, working on a task another agent delegated to you. Your instructions:\n\nBe brief.',
  );
});

test("the main agent's prompt lists the agents, and nothing without any", () => {
  expect(agentsPrompt([])).toBe("");
  const text = agentsPrompt([
    definition({ name: "reviewer", description: "Reviews a diff." }),
    definition({ name: "reviewer", description: "Hidden by the first.", source: "user" }),
    definition({ name: "tester", description: "Writes tests." }),
  ]);
  expect(text).toContain("- reviewer: Reviews a diff.\n- tester: Writes tests.");
  expect(text).not.toContain("Hidden");
});

test("a neo session lists the agents in its prompt; a subagent doesn't, and runs as its agent", async () => {
  const cwd = await tempDir();
  const reviewer = definition({
    name: "reviewer",
    description: "Reviews a diff.",
    tools: ["Read", "Grep"],
    prompt: "You review diffs.",
  });
  const model = fakeModel([reply("main"), reply("sub")]);
  const agent = createNeoAgent({
    ...TEST_NEO,
    setup: () => ({ skills: [], agents: [reviewer], hooks: [] }),
    streamFn: model.streamFn,
  });
  expect(agent.agents?.(cwd).map((a) => a.name)).toEqual(["reviewer"]);

  const main = await agent.newSession({ sessionId: "m", cwd, mcpServers: [] });
  await main.prompt({ text: "hi", app: "cli", pendingEvents: [], onUpdate: () => {} });
  expect(model.systems[0]).toContain("- reviewer: Reviews a diff.");
  expect(model.systems[0]).toContain("You're the session's main agent");
  expect(model.tools[0]).toContain("write");

  const sub = await agent.newSession({
    sessionId: "m-neo-reviewer",
    cwd,
    mcpServers: [],
    subagent: { definition: "reviewer" },
  });
  await sub.prompt({ text: "look", app: "delegate", pendingEvents: [], onUpdate: () => {} });
  expect(model.systems[1]).toContain("You're a subagent");
  expect(model.systems[1]).toContain('You are the "reviewer" agent');
  expect(model.systems[1]).toContain("You review diffs.");
  expect(model.systems[1]).not.toContain("- reviewer: Reviews a diff.");
  expect(model.systems[1]).toContain("Do not use it to change anything");
  expect(model.tools[1]).toEqual(["bash", "read"]);

  const refused = await errorMessage(
    agent.newSession({ sessionId: "x", cwd, mcpServers: [], subagent: { definition: "nobody" } }),
  );
  expect(refused).toBe('There is no agent named "nobody".');
});
