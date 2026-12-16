// The gateway's side of an app that has no MCP server the daemon can reach (a phone): its tools
// and skills come in its presence, and a call to one is sent back over the bus connection that
// registered the app, which answers it.
import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import type { AppPresence } from "@neoworks-dev/neo-protocol/types";
import type { Upstream } from "./upstream.ts";

/** Runs one of the app's tools on the connection that registered it. */
export type CallOwner = (
  tool: string,
  args: Record<string, unknown>,
  signal?: AbortSignal,
) => Promise<CallToolResult>;

/** Runs one of an app's tools on the connection `owner` that registered it. */
export type Carrier = (
  owner: object,
  app: string,
  tool: string,
  args: Record<string, unknown>,
  signal?: AbortSignal,
) => Promise<CallToolResult>;

/** Whether the presence brings tools or skills itself: it has no MCP server, and lists either. */
export function bringsOwn(presence: AppPresence): boolean {
  return (
    presence.mcp === undefined && (presence.tools !== undefined || presence.skills !== undefined)
  );
}

/** Whether two presences bring the same tools and skills. */
export function sameOwn(a: AppPresence, b: AppPresence): boolean {
  return (
    JSON.stringify([a.tools ?? [], a.skills ?? []]) ===
    JSON.stringify([b.tools ?? [], b.skills ?? []])
  );
}

/** What the gateway sees of an app that lists its tools and skills in its presence. */
export function busUpstream(presence: AppPresence, call: CallOwner): Upstream {
  return {
    listTools: () =>
      Promise.resolve(
        (presence.tools ?? []).map(({ name, description, inputSchema }) => ({
          name,
          description,
          inputSchema,
        })),
      ),
    // As with an MCP server's prompts, one without a description or text is no skill.
    listSkills: () =>
      Promise.resolve(
        (presence.skills ?? []).filter((s) => s.description.trim() !== "" && s.text.trim() !== ""),
      ),
    instructions: () => undefined,
    call,
    // Its tools only change with a new presence, which the registry takes in itself.
    onToolsChanged: () => undefined,
    close: () => Promise.resolve(),
  };
}
