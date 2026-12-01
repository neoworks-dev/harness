// neo's hashline read, edit and write on the gateway's MCP server, for an ACP harness that works
// with them in place of its own (Claude Code, with /settings claude-tools neo). They run in the
// session's directory and ask the way neo's own do: an edit with its diff, through the session's
// approvals mode. A file they change is announced like the agents' edits (file.changed).
import type { RequestPermission } from "@neoworks-dev/neo-protocol/agent";
import type { CallToolResult, Tool } from "@modelcontextprotocol/sdk/types.js";

export const FILE_TOOL_NAMES = ["read", "edit", "write"];

/** What a file tool gives back: its content, and for a write or an edit the file it changed. */
export interface FileToolResult {
  content: ({ type: "text"; text: string } | { type: "image"; data: string; mimeType: string })[];
  details?: unknown;
}

/** The tools themselves: neo's (neo.ts). */
export interface FileToolKit {
  /** Their names, descriptions and parameters (which don't depend on the directory). */
  list(): { name: string; description: string; parameters: unknown }[];
  /** Runs one in `cwd`; undefined when there is no such tool. Throws what failed. */
  run(
    name: string,
    args: Record<string, unknown>,
    call: {
      id: string;
      cwd: string;
      resolveAsset?: (handle: string) => string | undefined;
      ask: RequestPermission;
      signal?: AbortSignal;
    },
  ): Promise<FileToolResult | undefined>;
}

export interface FileToolsParts {
  kit: FileToolKit;
  /** The session's directory. */
  cwd: (session: string) => string;
  resolveAsset?: (handle: string) => string | undefined;
  /** How `agent` asks in the session (see Permissions.hook). */
  ask: (session: string, agent: string) => RequestPermission;
  /** A file the tools wrote. */
  changed: (path: string, session: string) => void;
}

/** A write's or an edit's details: the file and what it holds now. */
function isChange(details: unknown): details is { path: string; newText: string } {
  return (
    typeof details === "object" &&
    details !== null &&
    typeof (details as { path?: unknown }).path === "string" &&
    typeof (details as { newText?: unknown }).newText === "string"
  );
}

export class FileTools {
  private calls = 0;

  constructor(private readonly parts: FileToolsParts) {}

  /** The tools as MCP lists them. */
  list(): Tool[] {
    return this.parts.kit.list().map((tool) => ({
      name: tool.name,
      description: tool.description,
      inputSchema: { type: "object" as const, ...(tool.parameters as Record<string, unknown>) },
    }));
  }

  /** Runs `name` for `agent` in the session; a failure is the result's text, marked. */
  async call(
    name: string,
    args: Record<string, unknown>,
    signal: AbortSignal | undefined,
    session: string,
    agent: string,
  ): Promise<CallToolResult> {
    const { kit, cwd, resolveAsset, ask, changed } = this.parts;
    this.calls += 1;
    try {
      const result = await kit.run(name, args, {
        id: `files-${this.calls}`,
        cwd: cwd(session),
        resolveAsset,
        ask: ask(session, agent),
        signal,
      });
      if (!result)
        return { content: [{ type: "text", text: `Unknown tool ${name}.` }], isError: true };
      if (isChange(result.details)) changed(result.details.path, session);
      return { content: result.content };
    } catch (err) {
      const text = err instanceof Error ? err.message : String(err);
      return { content: [{ type: "text", text }], isError: true };
    }
  }
}
