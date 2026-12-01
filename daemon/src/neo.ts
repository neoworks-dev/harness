// neo, hosted: the one place the daemon reaches into the neo package. neo is a harness like the
// guests (it meets protocol's Agent); what it can't know on its own, the daemon hands it here: its
// part of config.json, the keys (credentials.ts), and for each session the skills, agent
// definitions and hooks of the user, the project and the enabled plugins. And its file tools,
// which the gateway offers the guests (gateway/file-tools.ts).
import { readFileSync } from "node:fs";
import { join } from "node:path";
import {
  createFileTools,
  createNeoAgent,
  type NeoAgentOptions,
  parseHarnessConfig,
  runFileTool,
} from "@neoworks-dev/neo";
import type { Agent } from "@neoworks-dev/neo-protocol/agent";
import { resolveAccount } from "./accounts.ts";
import { createCredentials } from "./credentials.ts";
import type { FileToolKit } from "./gateway/file-tools.ts";
import type { Logger } from "./log.ts";
import { authPaths, neoConfigDir } from "./paths.ts";
import { loadAgents } from "./plugins/agents.ts";
import { hookSources } from "./plugins/hooks.ts";
import { loadSkills } from "./plugins/skills.ts";
import { isRecord } from "./util.ts";

/** config.json's object; undefined when there is no file. Throws when it isn't valid. */
function readConfigFile(path: string): Record<string, unknown> | undefined {
  let text: string;
  try {
    text = readFileSync(path, "utf8");
  } catch (error) {
    if (error instanceof Error && "code" in error && error.code === "ENOENT") return undefined;
    throw error;
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    throw new Error(`${path} is not valid JSON`);
  }
  if (!isRecord(parsed)) throw new Error(`${path} must contain an object`);
  return parsed;
}

/**
 * neo as the user set it up: `$XDG_CONFIG_HOME/neo` (config.json, skills/, agents/, plugins/)
 * and the accounts. `overrides` replace parts of it; for tests.
 */
export function createNeo(
  log: Logger,
  env: Record<string, string | undefined> = process.env,
  overrides: Partial<NeoAgentOptions> = {},
): Agent {
  const dir = neoConfigDir(env);
  const configFile = join(dir, "config.json");
  const file = readConfigFile(configFile);
  const config = parseHarnessConfig(file, configFile, env);
  log.info(`agent: neo, model ${config.provider}/${config.modelId}`);
  const accounts = authPaths(env);
  const plugins = join(dir, "plugins");
  return createNeoAgent({
    config,
    credentials: createCredentials({
      ...accounts,
      apiKey: env.NEO_API_KEY || undefined,
      provider: config.provider,
    }),
    setup: (cwd) => ({
      skills: loadSkills(cwd, { user: join(dir, "skills"), plugins }),
      agents: loadAgents(cwd, { user: join(dir, "agents"), plugins }),
      hooks: hookSources(cwd, { config: file?.hooks, plugins }),
    }),
    tinyfishKey: async () =>
      env.TINYFISH_API_KEY || (await resolveAccount(accounts.authPath, "tinyfish"))?.apiKey,
    logger: log,
    ...overrides,
  });
}

/** neo's read, edit and write, for the gateway. */
export const neoFileTools: FileToolKit = {
  list: () =>
    createFileTools("/").map((tool) => ({
      name: tool.name,
      description: tool.description,
      parameters: tool.parameters,
    })),
  async run(name, args, call) {
    const tools = createFileTools(call.cwd, call.resolveAsset, call.ask);
    const tool = tools.find((t) => t.name === name);
    if (!tool) return undefined;
    const result = await runFileTool(tool, call.id, args, call.signal);
    return {
      content: result.content.map((c) =>
        c.type === "text"
          ? { type: "text" as const, text: c.text }
          : { type: "image" as const, data: c.data, mimeType: c.mimeType },
      ),
      details: result.details,
    };
  },
};
