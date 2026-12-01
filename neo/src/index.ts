// neo, the harness: an Agent (protocol's agent.ts) built from its settings, the keys and, per
// session, the skills, agents and hooks the daemon finds for it. And its file tools on their own,
// which the daemon offers other harnesses.
export {
  createNeoAgent,
  type Credentials,
  type NeoAgentOptions,
  type ResolvedAccount,
  type SessionSetup,
} from "./neo-agent.ts";
export { type HarnessConfig, parseHarnessConfig } from "./config.ts";
export { createFileTools, runFileTool, type FileChangeDetails } from "./file-tools.ts";
