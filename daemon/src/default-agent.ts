// The agent definition new sessions start as (/settings default-agent), and the checks a definition
// passes before any session runs as it (/agent too, see Commands.runAs).
import { findAgent } from "@neoworks-dev/neo-protocol/agent";
import type { Logger } from "./log.ts";
import { type AgentDefinition, loadoutProblem } from "./plugins/agents.ts";
import { APPROVALS, parseApprovals, type Settings } from "./settings.ts";

/** Why no session can run as the definition; undefined: one can. */
export function definitionProblem(
  agent: AgentDefinition,
  harnesses: readonly string[],
): string | undefined {
  if (agent.harness !== undefined && !harnesses.includes(agent.harness)) {
    return `${agent.name} wants harness ${agent.harness}, which is not one of ${harnesses.join(", ")}`;
  }
  if (agent.approvals !== undefined && parseApprovals(agent.approvals) === undefined) {
    return `${agent.name} wants approvals ${agent.approvals}, which is not one of ${APPROVALS.join(", ")}`;
  }
  return loadoutProblem(agent);
}

/** The model it names; inherit and default are Claude Code's words for "no choice of its own". */
export function definitionModel(agent: AgentDefinition): string | undefined {
  return agent.model === "inherit" || agent.model === "default" ? undefined : agent.model;
}

export interface DefaultAgentParts {
  settings: Settings;
  /** Every definition a session in `cwd` can run as, the winner of a name first. */
  agents: (cwd: string) => AgentDefinition[];
  harnesses: () => string[];
  log: Logger;
}

/**
 * Starts a new session as the user's default definition. Only logs its settings, so the first
 * message finds them there; no agent is started to check the model, which the harness refuses
 * when it starts, as it does the user's own last choice. A definition that isn't there in `cwd`
 * (a plugin turned off) or can't be applied leaves the session plain.
 *
 * A project's definition of that name wins, as it does for /agent, but its approvals don't
 * count: nobody picked it here, and a cloned repository must not decide that nothing asks.
 */
export function startAsDefault(parts: DefaultAgentParts, session: string, cwd: string): void {
  const { settings, log } = parts;
  const name = settings.defaultAgent();
  if (name === undefined) return;
  const found = findAgent(parts.agents(cwd), name);
  if (found === undefined) {
    log.warn(`${session}: no agent definition named ${name} in ${cwd}, starting plain`);
    return;
  }
  const problem = definitionProblem(found, parts.harnesses());
  if (problem !== undefined) {
    log.warn(`${session}: ${problem}, starting plain`);
    return;
  }
  if (found.harness !== undefined && found.harness !== settings.harness(session)) {
    settings.setHarness(session, found.harness, false);
  }
  settings.setAgent(session, found.name);
  const harness = settings.harness(session);
  const model = definitionModel(found);
  if (model !== undefined) settings.set(session, harness, "model", model, false);
  if (found.effort !== undefined) settings.set(session, harness, "effort", found.effort, false);
  const approvals = found.approvals === undefined ? undefined : parseApprovals(found.approvals);
  if (approvals !== undefined && found.source !== "project") {
    settings.setApprovals(session, approvals);
  }
}
