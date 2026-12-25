// The digest of a session's log (session.subscribe's `digest`): what happened, for a client that
// has the conversation from the view and draws panels beside it. A long log is mostly what tools
// returned and what edits wrote, which no panel shows.
import type {
  SessionEvent,
  SessionEventRecord,
  ToolCall,
  ToolCallUpdate,
} from "@neoworks-dev/neo-protocol/types";

/**
 * Cuts down `records` (in seq order). Calls of commands from seq `commandsFrom` on stay whole, with
 * their updates. Other calls lose their input, and of their updates only the first diff of each
 * file an agent changed is left, without its texts. Of usage and commands_available, which say how
 * things are now, the newest of each agent or harness is left.
 */
export function digest(records: SessionEventRecord[], commandsFrom: number): SessionEventRecord[] {
  const newest = new Map<string, number>();
  for (const { event, seq } of records) {
    const key = stateKey(event);
    if (key !== undefined) newest.set(key, seq);
  }
  const commands = new Set<string>();
  const agents = new Map<string, string | undefined>();
  const changed = new Set<string>();

  const call = (event: ToolCall, seq: number): ToolCall => {
    agents.set(event.toolCallId, event.agent);
    if (event.kind === "execute" && seq >= commandsFrom) {
      commands.add(event.toolCallId);
      return event;
    }
    const { rawInput: _, ...rest } = event;
    return rest;
  };

  const update = (event: ToolCallUpdate): ToolCallUpdate | undefined => {
    const { type, toolCallId } = event;
    if (commands.has(toolCallId)) return event;
    const content: NonNullable<ToolCallUpdate["content"]> = [];
    for (const part of event.content ?? []) {
      if (part.type !== "diff") continue;
      const key = `${agents.get(toolCallId) ?? ""}\0${part.path}`;
      if (changed.has(key)) continue;
      changed.add(key);
      // An oldText, even an empty one, says that the file was there before.
      const bare: typeof part = { type: "diff", path: part.path, newText: "" };
      if (part.oldText !== undefined) bare.oldText = "";
      content.push(bare);
    }
    return content.length > 0 ? { type, toolCallId, content } : undefined;
  };

  const out: SessionEventRecord[] = [];
  for (const record of records) {
    const { event, seq } = record;
    if (event.type === "tool_call") out.push({ ...record, event: call(event, seq) });
    else if (event.type === "tool_call_update") {
      const kept = update(event);
      if (kept) out.push({ ...record, event: kept });
    } else {
      const key = stateKey(event);
      if (key === undefined || newest.get(key) === seq) out.push(record);
    }
  }
  return out;
}

/** Whose state an event replaces, for the types where only the newest counts. */
function stateKey(event: SessionEvent): string | undefined {
  if (event.type === "usage") return `usage ${event.agent ?? ""}`;
  if (event.type === "commands_available") return `commands ${event.harness}`;
  return undefined;
}
