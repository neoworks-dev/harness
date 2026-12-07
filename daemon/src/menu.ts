// The / menu a client draws (session.commands): the commands the daemon answers itself, described
// here once so every client shows the same list, then a task command per configured guest, then
// what the harness the session runs on offers (its latest commands_available).
import type { SlashCommand } from "@neoworks-dev/neo-protocol/types";

/**
 * The commands the daemon answers itself (commands.ts, and /clear and /new, which the hub
 * answers), in menu order. `{harnesses}` in a hint is replaced with the harness names.
 */
export const DAEMON_MENU: readonly SlashCommand[] = [
  { name: "clear", description: "Clear the agent's context, keep the chat" },
  { name: "new", description: "Start a new session in this directory" },
  { name: "cd", description: "Move this session to another directory", hint: "[dir]" },
  { name: "model", description: "Show or set the model", hint: "[harness] [model]" },
  { name: "effort", description: "Show or set the reasoning effort", hint: "[harness] [level]" },
  { name: "mode", description: "Show or set the agent mode", hint: "[harness] [mode]" },
  { name: "harness", description: "Switch this session's agent", hint: "[{harnesses}]" },
  {
    name: "agent",
    description: "Run this session as an agent definition, with its settings",
    hint: "[name|none]",
  },
  {
    name: "resume",
    description: "Continue an earlier conversation of a guest",
    hint: "[{guests}]",
  },
  {
    name: "approvals",
    description: "Ask, review each edit, accept edits, or auto (no value: next)",
    hint: "[ask|review|edits|auto]",
  },
  { name: "title", description: "Write the session's title again" },
  {
    name: "title-model",
    description: "The model that writes session titles",
    hint: "[harness] [model|default]",
  },
  {
    name: "safesearch",
    description: "How much adult content web search may return",
    hint: "[strict|moderate|off]",
  },
  { name: "settings", description: "Your settings, for every session", hint: "[setting [value]]" },
  {
    name: "system-prompt",
    description: "Your words in every agent's system prompt",
    hint: "[text|clear]",
  },
  { name: "login", description: "Add an API key or an account", hint: "[provider]" },
  { name: "logout", description: "Remove a stored API key or account", hint: "[provider]" },
  { name: "accounts", description: "List the API keys and accounts in use" },
  { name: "plugin", description: "Marketplaces and plugins", hint: "[install|enable|…]" },
  {
    name: "surface",
    description: "Open a surface (a bar, panel or page), close one, or list them",
    hint: "[name|close name]",
  },
];

export interface MenuParts {
  /** The configured guests, by name, with what to call them. */
  guests: { name: string; title: string }[];
  /** Every harness /harness takes, the daemon's own agent first. */
  harnesses: string[];
  /** The harness the session runs on. */
  harness: string;
  /** What that harness last said it offers (commands_available); none when it hasn't. */
  offered: readonly SlashCommand[];
}

export function slashMenu(parts: MenuParts): SlashCommand[] {
  const fill = (hint: string): string =>
    hint
      .replace("{harnesses}", parts.harnesses.join("|"))
      .replace("{guests}", parts.guests.map((guest) => guest.name).join("|"));
  const menu: SlashCommand[] = DAEMON_MENU.map((command) =>
    command.hint === undefined ? { ...command } : { ...command, hint: fill(command.hint) },
  );
  for (const guest of parts.guests) {
    menu.push({
      name: guest.name,
      description: `Give a task to ${guest.title}`,
      hint: "<task>",
      required: true,
    });
  }
  const taken = new Set(menu.map((command) => command.name));
  for (const command of parts.offered) {
    if (taken.has(command.name)) continue;
    taken.add(command.name);
    menu.push({ ...command, harness: parts.harness });
  }
  return menu;
}
