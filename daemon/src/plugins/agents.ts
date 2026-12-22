// Agent definitions (#24): named subagents written as Claude Code writes them, a markdown file
// with frontmatter and the system prompt as its body.
//
//   ---
//   name: reviewer
//   description: Reviews a diff for correctness. Use after a change is made.
//   tools: Read, Grep, Bash
//   model: sonnet
//   ---
//   You review diffs…
//
// They come from `<cwd>/.neo/agents/*.md` (the project's), `~/.config/neo/agents/*.md` (the
// user's), `agents/*.md` of each enabled plugin (registry.ts) and, for a session to run as only,
// the ones neo ships (daemon/agents). When a name is defined twice the project's wins over the
// user's, which wins over a plugin's, which wins over a shipped one (findAgent, in protocol). A
// plugin's agent is also known as `plugin:name`, which is how plugins refer to each other's.
//
// neo runs them as subagents (neo/src/agents.ts says how), and a session can run as one itself
// (/agent, session.create {agent}; commands.ts): then `harness`, `model`, `effort` and `approvals`
// are applied as if the user had typed them, the body goes into the system prompt, and
// `disallowedTools`, `plugins`, `work` and `show-dont-tell` decide what the session loads (see
// SessionLoadout). Not read: color, maxTurns, skills, hooks and whatever else a Claude Code agent
// can carry. Every key is kept in `frontmatter` all the same, for apps (agents.list): Kit's
// `sites`, `allow` and `always-ask` are theirs, not the daemon's.
import { readdirSync, readFileSync } from "node:fs";
import { basename, join, resolve } from "node:path";
import type { AgentSource } from "@neoworks-dev/neo-protocol/agent";
import type { AgentDefinitionInfo, Work } from "@neoworks-dev/neo-protocol/types";
import { parseWork, WORKS } from "../settings.ts";
import { enabledPlugins } from "./registry.ts";
import { isRecord } from "../util.ts";

/** A frontmatter value as written: its text, or the items of a list. */
export type FrontmatterValue = string | string[];

export interface AgentDefinition {
  name: string;
  /** When to use it: what the main agent's prompt lists. */
  description: string;
  /** The body of the file: the agent's instructions. */
  prompt: string;
  /** Claude Code tool names as written; absent: all tools. */
  tools?: string[];
  disallowedTools?: string[];
  /** As written. See `agentModel`. */
  model?: string;
  /** For a session that runs as it (not for a subagent): the harness, as /harness takes it. */
  harness?: string;
  /** As /effort takes it. */
  effort?: string;
  /** As /approvals takes it. */
  approvals?: string;
  /** For a session: Claude Code plugins, `name@marketplace` to switch on, `-` in front for off. */
  plugins?: string[];
  /** For a session: `coding` or `computer`, over the user's setting. */
  work?: string;
  /** For a session: `show-dont-tell`, `on` or `off`, over the user's setting. */
  showDontTell?: string;
  /** Every key of the frontmatter, as written (the description whole, not cut). */
  frontmatter: Record<string, FrontmatterValue>;
  source: AgentSource;
  path: string;
  /** The plugin's name (not its id), for a plugin's agent. */
  plugin?: string;
}

/** A description longer than this is cut: the prompt carries one for every agent. */
const DESCRIPTION_LIMIT = 400;

function unquote(value: string): string {
  const quote = value[0];
  if (quote === '"' && value.length >= 2 && value.endsWith('"')) {
    try {
      const parsed: unknown = JSON.parse(value);
      if (typeof parsed === "string") return parsed;
    } catch {
      // Not JSON escapes: the text between the quotes as it is.
    }
    return value.slice(1, -1);
  }
  if (quote === "'" && value.length >= 2 && value.endsWith("'")) {
    return value.slice(1, -1).replaceAll("''", "'");
  }
  return value;
}

/** A frontmatter value: its text, and its items when it was a list. */
interface Field {
  text: string;
  items?: string[];
}

/**
 * The part of YAML agent files use: `key: value` at the left edge, with the value on the line, a
 * `|` or `>` block under it, plain text continued on indented lines, or `- item` lines. Lenient
 * where YAML is strict (a description may hold colons), which is how Claude Code reads them.
 */
function parseFields(block: string): Map<string, Field> {
  const fields = new Map<string, Field>();
  const lines = block.split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const match = /^([A-Za-z_][\w-]*):[ \t]*(.*)$/.exec(lines[i] ?? "");
    if (!match) continue;
    const key = match[1] ?? "";
    const inline = (match[2] ?? "").trim();
    const rest: string[] = [];
    while (i + 1 < lines.length) {
      const next = lines[i + 1] ?? "";
      if (next.trim() !== "" && !/^\s/.test(next) && !next.startsWith("- ")) break;
      rest.push(next);
      i++;
    }
    while (rest.at(-1)?.trim() === "") rest.pop();
    const indent = Math.min(
      ...rest
        .filter((line) => line.trim() !== "")
        .map((line) => /^\s*/.exec(line)?.[0].length ?? 0),
    );
    const dedented = rest.map((line) => line.slice(Number.isFinite(indent) ? indent : 0));
    if (/^[|>][+-]?$/.test(inline)) {
      const folded = inline.startsWith(">");
      const text = folded
        ? dedented
            .join("\n")
            .split(/\n{2,}/)
            .map((paragraph) => paragraph.replaceAll("\n", " "))
            .join("\n")
        : dedented.join("\n");
      fields.set(key, { text: text.trim() });
    } else if (inline === "" && dedented.some((line) => line.startsWith("- "))) {
      const items = dedented
        .filter((line) => line.startsWith("- "))
        .map((line) => unquote(line.slice(2).trim()));
      fields.set(key, { text: items.join(", "), items });
    } else {
      const text = [inline, ...dedented.map((line) => line.trim())].filter(Boolean).join(" ");
      fields.set(key, { text: unquote(text) });
    }
  }
  return fields;
}

/** `Read, Grep` or `["Read", "Grep"]` or a YAML list; commas inside parentheses stay together. */
function toolList(field: Field | undefined): string[] | undefined {
  if (!field) return undefined;
  if (field.items) return field.items;
  let text = field.text.trim();
  if (text.startsWith("[") && text.endsWith("]")) {
    try {
      const parsed: unknown = JSON.parse(text);
      if (Array.isArray(parsed)) return parsed.filter((item) => typeof item === "string");
    } catch {
      text = text.slice(1, -1);
    }
  }
  const items: string[] = [];
  let depth = 0;
  let current = "";
  for (const char of text) {
    if (char === "(") depth++;
    else if (char === ")") depth = Math.max(0, depth - 1);
    if (char === "," && depth === 0) {
      items.push(current);
      current = "";
    } else {
      current += char;
    }
  }
  items.push(current);
  return items.map((item) => unquote(item.trim())).filter((item) => item !== "");
}

/** What the main agent reads of a description: the first part, before the examples. */
function shortDescription(text: string): string {
  const cut = text.split(/<example|\n\s*Examples?:/i)[0] ?? text;
  const flat = cut.replace(/\s+/g, " ").trim();
  return flat.length > DESCRIPTION_LIMIT ? `${flat.slice(0, DESCRIPTION_LIMIT - 1)}…` : flat;
}

/**
 * An agent file: frontmatter, then the body. The name defaults to `fallbackName` (the file's).
 * Undefined without frontmatter, without a description or without a body.
 */
export function parseAgent(
  text: string,
  fallbackName: string,
): Omit<AgentDefinition, "source" | "path" | "plugin"> | undefined {
  const match = /^---[ \t]*\r?\n([\s\S]*?)\r?\n---[ \t]*(?:\r?\n|$)/.exec(text);
  if (!match?.[1]) return undefined;
  const fields = parseFields(match[1]);
  const description = shortDescription(fields.get("description")?.text ?? "");
  const prompt = text.slice(match[0].length).trim();
  if (description === "" || prompt === "") return undefined;
  const agent: Omit<AgentDefinition, "source" | "path" | "plugin"> = {
    name: fields.get("name")?.text || fallbackName,
    description,
    prompt,
    frontmatter: frontmatterOf(fields),
  };
  const tools = toolList(fields.get("tools"));
  if (tools) agent.tools = tools;
  const disallowed = toolList(fields.get("disallowedTools"));
  if (disallowed) agent.disallowedTools = disallowed;
  const plugins = toolList(fields.get("plugins"));
  if (plugins) agent.plugins = plugins;
  for (const key of ["model", "harness", "effort", "approvals", "work"] as const) {
    const value = fields.get(key)?.text;
    if (value) agent[key] = value;
  }
  const show = fields.get("show-dont-tell")?.text;
  if (show) agent.showDontTell = show;
  return agent;
}

/** Every key as written: the items of a list (YAML's or an inline `[a, b]`), else the text. */
function frontmatterOf(fields: Map<string, Field>): Record<string, FrontmatterValue> {
  const out: Record<string, FrontmatterValue> = {};
  for (const [key, field] of fields) {
    const text = field.text.trim();
    const inline = text.startsWith("[") && text.endsWith("]");
    out[key] = field.items ?? (inline ? (toolList(field) ?? text) : field.text);
  }
  return out;
}

/** What apps get of a definition (agents.list): the settings it carries and every key it has. */
export function agentDefinitionInfo(agent: AgentDefinition): AgentDefinitionInfo {
  const info: AgentDefinitionInfo = {
    name: agent.name,
    description: agent.description,
    source: agent.source,
    frontmatter: agent.frontmatter,
  };
  if (agent.plugin) info.plugin = agent.plugin;
  for (const key of ["harness", "model", "effort", "approvals"] as const) {
    const value = agent[key];
    if (value !== undefined) info[key] = value;
  }
  return info;
}

/**
 * What a session that runs as the definition loads, for its own agent only (not one it delegates
 * to). `tools` is not among it: an allowlist is a subagent's, on a session it would cut off neo's
 * MCP tools without a word.
 */
export interface SessionLoadout {
  /** Claude Code tool names as written, taken from the harness's tools. */
  disallowedTools?: string[];
  /** Claude Code's `enabledPlugins`: `name@marketplace` to on or off. */
  plugins?: Record<string, boolean>;
  work?: Work;
  showDontTell?: boolean;
}

const PLUGIN_ENTRY = /^-?[^\s@-][^\s@]*@[^\s@]+$/;

/** Why a session can't run as the definition with what it says it loads; undefined: it can. */
export function loadoutProblem(agent: AgentDefinition): string | undefined {
  const plugin = agent.plugins?.find((entry) => !PLUGIN_ENTRY.test(entry));
  if (plugin !== undefined) {
    return `${agent.name} lists plugin ${plugin}, which is not name@marketplace or -name@marketplace`;
  }
  if (agent.work !== undefined && parseWork(agent.work) === undefined) {
    return `${agent.name} wants work ${agent.work}, which is not one of ${WORKS.join(", ")}`;
  }
  if (agent.showDontTell !== undefined && !["on", "off"].includes(agent.showDontTell)) {
    return `${agent.name} wants show-dont-tell ${agent.showDontTell}, which is not one of on, off`;
  }
  return undefined;
}

/**
 * The definition's loadout. What loadoutProblem would refuse is left out: the file may have been
 * edited since the session took it.
 */
export function sessionLoadout(agent: AgentDefinition): SessionLoadout {
  const loadout: SessionLoadout = {};
  if (agent.disallowedTools?.length) loadout.disallowedTools = agent.disallowedTools;
  const plugins = (agent.plugins ?? []).filter((entry) => PLUGIN_ENTRY.test(entry));
  if (plugins.length > 0) {
    loadout.plugins = Object.fromEntries(
      plugins.map((entry) =>
        entry.startsWith("-") ? [entry.slice(1), false] : [entry, true as boolean],
      ),
    );
  }
  const work = agent.work === undefined ? undefined : parseWork(agent.work);
  if (work !== undefined) loadout.work = work;
  if (agent.showDontTell === "on") loadout.showDontTell = true;
  if (agent.showDontTell === "off") loadout.showDontTell = false;
  return loadout;
}

/**
 * What a session that runs as the definition adds to its system prompt (its own agent's, and a
 * guest's as its main harness).
 */
export function sessionInstructions(agent: AgentDefinition): string {
  return `You are running as the "${agent.name}" agent. Your instructions:\n\n${agent.prompt}`;
}

function readAgents(dir: string, source: AgentSource, plugin?: string): AgentDefinition[] {
  let entries: string[];
  try {
    entries = readdirSync(dir).sort();
  } catch {
    return [];
  }
  const agents: AgentDefinition[] = [];
  for (const entry of entries) {
    if (!entry.endsWith(".md")) continue;
    const path = join(dir, entry);
    let text: string;
    try {
      text = readFileSync(path, "utf8");
    } catch {
      continue;
    }
    const parsed = parseAgent(text, basename(entry, ".md"));
    if (!parsed) continue;
    const agent: AgentDefinition = { ...parsed, source, path };
    if (plugin) agent.plugin = plugin;
    agents.push(agent);
  }
  return agents;
}

/** Folders and files a plugin's manifest adds to `agents/`. */
function manifestAgentPaths(root: string): string[] {
  let manifest: unknown;
  try {
    manifest = JSON.parse(readFileSync(join(root, ".claude-plugin", "plugin.json"), "utf8"));
  } catch {
    return [];
  }
  if (!isRecord(manifest)) return [];
  const declared = manifest.agents;
  const list = Array.isArray(declared) ? declared : [declared];
  return list
    .filter((entry): entry is string => typeof entry === "string")
    .map((p) => resolve(root, p));
}

export interface AgentDirs {
  /** The user's folder of agents (~/.config/neo/agents). */
  user?: string;
  /** Where plugins are installed (HarnessConfig.plugins). */
  plugins?: string;
  /** The definitions neo ships (daemon/agents), for a session to run as. */
  builtin?: string;
}

/**
 * Every definition a session in `cwd` knows, the project's first, then the user's, then the
 * plugins' (by plugin id), then the shipped ones. `findAgent` takes the first that fits, so
 * earlier ones win.
 */
export function loadAgents(cwd: string, dirs: AgentDirs): AgentDefinition[] {
  const all = readAgents(join(cwd, ".neo", "agents"), "project");
  if (dirs.user) all.push(...readAgents(dirs.user, "user"));
  for (const plugin of enabledPlugins(dirs.plugins)) {
    all.push(...readAgents(join(plugin.root, "agents"), "plugin", plugin.name));
    for (const extra of manifestAgentPaths(plugin.root)) {
      if (extra.endsWith(".md")) {
        const [dir, file] = [join(extra, ".."), basename(extra)];
        all.push(
          ...readAgents(dir, "plugin", plugin.name).filter((a) => basename(a.path) === file),
        );
      } else {
        all.push(...readAgents(extra, "plugin", plugin.name));
      }
    }
  }
  if (dirs.builtin) all.push(...readAgents(dirs.builtin, "builtin"));
  return all;
}
