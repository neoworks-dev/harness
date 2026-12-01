import { CORE_PROMPT, GUEST_ROLE, MAIN_ROLE } from "@neoworks-dev/neo-protocol/prompt";
import type { Skill } from "./tools/skill.ts";

/** neo's own: where it works, as the session tells it. */
const NEO_SESSION = `A session's first message starts with <session cwd=…/>, the directory you work in; other
apps don't share it, so give them absolute paths.`;

/** The whole of neo's prompt for the session's main agent, without skills. */
export const SYSTEM_PROMPT = `${CORE_PROMPT}\n\n${MAIN_ROLE}\n\n${NEO_SESSION}`;

/**
 * The prompt a session runs on: the static text, then the skills it found. That list changes only
 * when the skills do (new files), never with what happens in a session. A subagent is told it is
 * one, and of no agents to delegate to.
 */
export function systemPrompt(skills: Skill[], agents = "", subagent = false): string {
  const own = subagent ? `${CORE_PROMPT}\n\n${GUEST_ROLE}\n\n${NEO_SESSION}` : SYSTEM_PROMPT;
  const base = agents === "" ? own : `${own}\n\n${agents}`;
  if (skills.length === 0) return base;
  const lines = skills.map((skill) => `- ${skill.name}: ${skill.description}`);
  return `${base}

Skills are instructions for particular kinds of work and are not in this prompt. Before you
start work one of them covers, load it with the skill tool: skill {name}. Go by what the
request is, not by its words: the user won't name a skill, so load one whenever its
description fits what you are about to do.

${lines.join("\n")}`;
}
