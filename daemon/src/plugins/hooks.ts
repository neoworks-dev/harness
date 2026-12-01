// Where neo's hooks (#23) are configured, in Claude Code's settings shape: the `hooks` key of
// ~/.config/neo/config.json, `<cwd>/.neo/settings.json`, and each enabled plugin's
// `hooks/hooks.json` and what its manifest says. neo parses and runs them (neo/src/hooks.ts).
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { isRecord } from "../util.ts";
import { enabledPlugins, type Plugin } from "./registry.ts";

/** One place hooks are configured (neo's HookSource). */
export interface HookSource {
  value: unknown;
  /** Where it was written, for messages: "plugin hookify@official", ".neo/settings.json". */
  source: string;
  plugin?: Plugin;
}

/** A settings-shaped value: `{ hooks: {…} }`, or the events directly. */
function hooksOf(value: unknown): unknown {
  return isRecord(value) && "hooks" in value ? value.hooks : value;
}

function readJsonFile(path: string): unknown {
  try {
    return JSON.parse(readFileSync(path, "utf8"));
  } catch {
    return undefined;
  }
}

/** What a plugin's manifest says about its hooks: inline, or a path (or paths) in the plugin. */
function manifestHooks(plugin: Plugin): unknown[] {
  const manifest = readJsonFile(join(plugin.root, ".claude-plugin", "plugin.json"));
  if (!isRecord(manifest)) return [];
  const declared = manifest.hooks;
  if (declared === undefined) return [];
  const found: unknown[] = [];
  for (const entry of Array.isArray(declared) ? declared : [declared]) {
    if (typeof entry !== "string") {
      found.push(hooksOf(entry));
      continue;
    }
    const file = readJsonFile(join(plugin.root, entry));
    if (file !== undefined) found.push(hooksOf(file));
  }
  return found;
}

export interface HookPlaces {
  /** The `hooks` of config.json, as written. */
  config?: unknown;
  /** The plugins directory (registry.ts). */
  plugins?: string;
}

/** The hooks a session in `cwd` runs, the user's first, then the project's, then the plugins'. */
export function hookSources(cwd: string, places: HookPlaces): HookSource[] {
  const sources: HookSource[] = [];
  if (places.config !== undefined) {
    sources.push({ value: places.config, source: "the hooks of config.json" });
  }
  const projectFile = join(cwd, ".neo", "settings.json");
  if (existsSync(projectFile)) {
    sources.push({ value: hooksOf(readJsonFile(projectFile)), source: ".neo/settings.json" });
  }
  for (const plugin of enabledPlugins(places.plugins)) {
    const source = `plugin ${plugin.id}`;
    const file = join(plugin.root, "hooks", "hooks.json");
    if (existsSync(file)) sources.push({ value: hooksOf(readJsonFile(file)), source, plugin });
    for (const inline of manifestHooks(plugin)) sources.push({ value: inline, source, plugin });
  }
  return sources;
}
