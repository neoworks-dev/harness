// Agent definitions as the daemon reads them (plugins/agents.ts), and how a name finds one
// (findAgent, protocol).
import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { findAgent, listAgents } from "@neoworks-dev/neo-protocol/agent";
import { loadAgents, parseAgent } from "../src/plugins/agents.ts";
import { tempDir } from "./helpers.ts";

const FIXTURES = join(import.meta.dir, "fixtures", "agents");
const fixture = (name: string): string => readFileSync(join(FIXTURES, name), "utf8");

const SIMPLE = `---
name: reviewer
description: Reviews a diff for correctness. Use after a change is made.
tools: Read, Grep, Bash
model: sonnet
---
You review diffs.
`;

test("the issue's own example parses", () => {
  expect(parseAgent(SIMPLE, "file")).toEqual({
    name: "reviewer",
    description: "Reviews a diff for correctness. Use after a change is made.",
    prompt: "You review diffs.",
    tools: ["Read", "Grep", "Bash"],
    model: "sonnet",
    frontmatter: {
      name: "reviewer",
      description: "Reviews a diff for correctness. Use after a change is made.",
      tools: "Read, Grep, Bash",
      model: "sonnet",
    },
  });
});

test("every frontmatter key is kept as written, the ones the daemon doesn't know too", () => {
  const text = `---
name: support
description: Answers support chats.
harness: claude
model: sonnet
effort: low
approvals: auto
sites: ["*.example.com", help.example.org]
allow:
  - read
  - "web_fetch"
always-ask: true
notes: >
  Folded
  text.
---
Be brief.`;
  const agent = parseAgent(text, "file");
  expect(agent).toMatchObject({
    harness: "claude",
    model: "sonnet",
    effort: "low",
    approvals: "auto",
  });
  expect(agent?.frontmatter).toEqual({
    name: "support",
    description: "Answers support chats.",
    harness: "claude",
    model: "sonnet",
    effort: "low",
    approvals: "auto",
    // An inline list and a YAML list are both lists; true stays text.
    sites: ["*.example.com", "help.example.org"],
    allow: ["read", "web_fetch"],
    "always-ask": "true",
    notes: "Folded text.",
  });
});

test("real agents from the official marketplace parse", () => {
  const reviewer = parseAgent(fixture("code-reviewer.md"), "x");
  expect(reviewer).toMatchObject({
    name: "code-reviewer",
    model: "sonnet",
    tools: [
      "Glob",
      "Grep",
      "LS",
      "Read",
      "NotebookRead",
      "WebFetch",
      "TodoWrite",
      "WebSearch",
      "KillShell",
      "BashOutput",
    ],
  });
  expect(reviewer?.description).toStartWith("Reviews code for bugs");
  expect(reviewer?.prompt).toStartWith("You are an expert code reviewer");

  // Tools as a JSON list, a block description with examples.
  const creator = parseAgent(fixture("agent-creator.md"), "x");
  expect(creator?.name).toBe("agent-creator");
  expect(creator?.tools).toEqual(["Write", "Read"]);
  expect(creator?.description).toStartWith("Use this agent when the user asks to");
  expect(creator?.description).not.toContain("<example>");
  expect(creator?.model).toBe("sonnet");

  // A tools list with a subagent permission in it.
  const explore = parseAgent(fixture("explore.md"), "x");
  expect(explore?.tools).toEqual(["Read", "Glob", "Grep", "Bash"]);
  expect(parseAgent(fixture("scan-loader.md"), "x")?.tools).toEqual(["Read"]);
  expect(parseAgent(fixture("math-proof-worker.md"), "x")).toMatchObject({
    tools: ["Read", "Write", "Edit"],
    model: "inherit",
  });
});

test("frontmatter forms: YAML lists, quotes, folded text, colons in a description", () => {
  const text = `---
name: "quoted"
description: >
  First line
  of the text.

  Second paragraph.
tools:
  - Read
  - "Bash"
disallowedTools: ["Write"]
model: 'openrouter/deepseek/x'
---
Body`;
  expect(parseAgent(text, "f")).toEqual({
    name: "quoted",
    description: "First line of the text. Second paragraph.",
    prompt: "Body",
    tools: ["Read", "Bash"],
    disallowedTools: ["Write"],
    model: "openrouter/deepseek/x",
    frontmatter: {
      name: "quoted",
      description: "First line of the text.\nSecond paragraph.",
      tools: ["Read", "Bash"],
      disallowedTools: ["Write"],
      model: "openrouter/deepseek/x",
    },
  });
  const colon = "---\ndescription: Use when: the user asks, e.g. this\n---\nBody";
  expect(parseAgent(colon, "file-name")).toMatchObject({
    name: "file-name",
    description: "Use when: the user asks, e.g. this",
  });
  const escaped = '---\ndescription: "One.\\n\\nTwo."\n---\nBody';
  expect(parseAgent(escaped, "f")?.description).toBe("One. Two.");
  const parens = "---\ndescription: d\ntools: Read, Agent(a:b, c:d), Bash\n---\nBody";
  expect(parseAgent(parens, "f")?.tools).toEqual(["Read", "Agent(a:b, c:d)", "Bash"]);
});

test("a file without frontmatter, description or body is not an agent", () => {
  expect(parseAgent("Just text", "f")).toBeUndefined();
  expect(parseAgent("---\nname: a\n---\nBody", "f")).toBeUndefined();
  expect(parseAgent("---\ndescription: d\n---\n", "f")).toBeUndefined();
});

async function setup(): Promise<{
  cwd: string;
  user: string;
  plugins: string;
  put: (dir: string, file: string, name: string, description: string) => Promise<void>;
}> {
  const base = await tempDir();
  const cwd = join(base, "project");
  const user = join(base, "user-agents");
  const plugins = join(base, "plugins");
  await mkdir(plugins, { recursive: true });
  const put = async (
    dir: string,
    file: string,
    name: string,
    description: string,
  ): Promise<void> => {
    await mkdir(dir, { recursive: true });
    await writeFile(
      join(dir, file),
      `---\nname: ${name}\ndescription: ${description}\n---\nBody of ${description}`,
    );
  };
  return { cwd, user, plugins, put };
}

async function install(plugins: string, id: string): Promise<string> {
  const root = join(plugins, "cache", id);
  const file = join(plugins, "installed.json");
  let installed: { version: 1; plugins: Record<string, unknown> } = { version: 1, plugins: {} };
  try {
    installed = JSON.parse(readFileSync(file, "utf8"));
  } catch {
    // the first plugin
  }
  installed.plugins[id] = { root, version: "1", installedAt: "t" };
  await writeFile(file, JSON.stringify(installed));
  return root;
}

test("the project's agent wins over the user's, which wins over a plugin's", async () => {
  const { cwd, user, plugins, put } = await setup();
  const root = await install(plugins, "tools@market");
  await put(join(root, "agents"), "a.md", "reviewer", "from the plugin");
  await put(join(root, "agents"), "b.md", "only-plugin", "plugin only");
  await put(user, "a.md", "reviewer", "from the user");
  await put(user, "b.md", "only-user", "user only");
  await put(join(cwd, ".neo", "agents"), "a.md", "reviewer", "from the project");

  const all = loadAgents(cwd, { user, plugins });
  expect(findAgent(all, "reviewer")?.description).toBe("from the project");
  expect(findAgent(all, "Reviewer")?.source).toBe("project");
  expect(listAgents(all).map((a) => [a.name, a.source])).toEqual([
    ["reviewer", "project"],
    ["only-user", "user"],
    ["only-plugin", "plugin"],
  ]);

  // Without the project's, the user's wins; without both, the plugin's. The qualified name
  // reaches the plugin's whatever the others are.
  const noProject = loadAgents(join(cwd, "elsewhere"), { user, plugins });
  expect(findAgent(noProject, "reviewer")?.description).toBe("from the user");
  expect(findAgent(all, "tools:reviewer")?.description).toBe("from the plugin");
  const pluginOnly = loadAgents(join(cwd, "elsewhere"), { plugins });
  expect(findAgent(pluginOnly, "reviewer")).toMatchObject({
    description: "from the plugin",
    plugin: "tools",
  });
  expect(findAgent(all, "nobody")).toBeUndefined();
  expect(findAgent(all, "other:reviewer")).toBeUndefined();
});

test("a disabled plugin's agents are not there", async () => {
  const { cwd, plugins, put } = await setup();
  const root = await install(plugins, "off@market");
  await put(join(root, "agents"), "a.md", "ghost", "never");
  await writeFile(
    join(plugins, "installed.json"),
    JSON.stringify({
      version: 1,
      plugins: { "off@market": { root, version: "1", installedAt: "t", enabled: false } },
    }),
  );
  expect(loadAgents(cwd, { plugins })).toEqual([]);
});
