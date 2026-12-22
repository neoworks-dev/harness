// Agent definitions (#24) as neo runs them: named subagents written as Claude Code writes them.
// The daemon finds and reads them (daemon/src/plugins/agents.ts) and hands a session the ones it
// has; this is what neo does with one.
//
// `delegate {agent: "reviewer", task}` runs neo with the body as its instructions, the tools the
// list allows (tool-names.ts maps Claude Code's names) and the model. `model:` is a neo model
// setting ("openrouter/deepseek/deepseek-v4-flash"), except Claude Code's own names: sonnet,
// opus, haiku, inherit and claude-* ids stand for whatever model the session has, because they
// name models neo has no account for.
import { type AgentInfo, type AgentSource, listAgents } from "@neoworks-dev/neo-protocol/agent";
import { neoToolsFor, SEARCH_ONLY } from "./tool-names.ts";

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
  source: AgentSource;
  path: string;
  /** The plugin's name (not its id), for a plugin's agent. */
  plugin?: string;
}

/**
 * The neo model setting an agent runs with, if it names one. Claude Code's own aliases (sonnet,
 * opus, haiku, inherit, default) and claude-* ids are models neo has no account for; they stand
 * for the session's model, so nothing is set.
 */
export function agentModel(agent: AgentDefinition): string | undefined {
  const model = agent.model?.trim();
  if (!model) return undefined;
  const lower = model.toLowerCase();
  if (["sonnet", "opus", "haiku", "inherit", "default"].includes(lower)) return undefined;
  if (lower.startsWith("claude-")) return undefined;
  return model;
}

export function agentInfo(agent: AgentDefinition): AgentInfo {
  const info: AgentInfo = {
    name: agent.name,
    description: agent.description,
    source: agent.source,
  };
  const model = agentModel(agent);
  if (model) info.model = model;
  if (agent.plugin) info.plugin = agent.plugin;
  return info;
}

/** Neo tools that go with the Claude Code name in disallowedTools (edit leaves read alone). */
function neoToolsToRemove(entry: string): string[] {
  const bare = entry.trim().replace(/\(.*$/s, "").toLowerCase();
  if (SEARCH_ONLY.has(bare)) return [];
  if (bare === "edit" || bare === "multiedit") return ["edit"];
  return neoToolsFor(entry);
}

/** Whether a neo tool is one the agent may use; all of them without a `tools` list. */
export function toolFilter(
  agent: Pick<AgentDefinition, "tools" | "disallowedTools">,
): (neoTool: string) => boolean {
  const allowed = agent.tools ? new Set(agent.tools.flatMap(neoToolsFor)) : undefined;
  const denied = new Set((agent.disallowedTools ?? []).flatMap(neoToolsToRemove));
  return (tool) => (allowed === undefined || allowed.has(tool)) && !denied.has(tool);
}

/**
 * The same for a session's own agent, which only loses tools. An `mcp__server__tool` entry takes
 * nothing here: neo reaches every connector through tools_search and tools_call, so it would
 * cut off all of them.
 */
export function sessionToolFilter(disallowed: string[]): (neoTool: string) => boolean {
  const named = disallowed.filter((entry) => !entry.trim().toLowerCase().startsWith("mcp__"));
  return toolFilter({ disallowedTools: named });
}

/** An agent whose shell is there to search (Grep, Glob, LS) and not to change anything. */
export function shellIsForLooking(agent: AgentDefinition): boolean {
  if (!agent.tools) return false;
  const bare = agent.tools.map((entry) => entry.trim().replace(/\(.*$/s, "").toLowerCase());
  const searches = bare.some((entry) => SEARCH_ONLY.has(entry));
  const changes = bare.some((entry) => ["bash", "write", "edit", "multiedit"].includes(entry));
  return searches && !changes;
}

/**
 * Neo's instructions with the agent's under them. The agent's tools may not all be there; what
 * it was told to use is.
 */
export function agentPrompt(base: string, agent: AgentDefinition): string {
  let prompt = `${base}

You are the "${agent.name}" agent, working on a task another agent delegated to you. Your instructions:

${agent.prompt}`;
  if (shellIsForLooking(agent)) {
    prompt +=
      "\n\nbash is there for you to look around (grep, find, ls, cat, git log and the like). " +
      "Do not use it to change anything.";
  }
  return prompt;
}

/** The section of the main agent's prompt that lists the agents it can delegate to. */
export function agentsPrompt(agents: readonly AgentDefinition[]): string {
  const lines = listAgents(agents).map((agent) => `- ${agent.name}: ${agent.description}`);
  if (lines.length === 0) return "";
  return `delegate also runs agents defined for this user and project: give their name as its
agent, instead of neo, claude or codex, and it runs neo with the instructions, tools and model
the definition gives. Delegate to one when its description fits the work.

${lines.join("\n")}`;
}
