// What fills a session's agent's context (session.context): its log read back from where the
// context last started over (the session's start, a compaction, /clear), each entry's text
// counted as tokens and summed by what it is. The counts are estimates (about four characters a
// token); the agent's own last report of how much is used scales them, and what the log doesn't
// hold (the system prompt, tool definitions, instructions) is the rest.
import type {
  SessionContext,
  SessionContextItem,
  SessionContextKind,
  SessionEventRecord,
} from "@neoworks-dev/neo-protocol/types";

/** Characters per token, roughly, for English prose and code alike. */
const CHARS_PER_TOKEN = 4;
/** How many of the biggest entries the answer lists. */
const LARGEST = 8;
const COMPACTION_TITLE = "Compact conversation";

function tokensOf(chars: number): number {
  return Math.ceil(chars / CHARS_PER_TOKEN);
}

function json(value: unknown): string {
  if (value === undefined) return "";
  if (typeof value === "string") return value;
  try {
    return JSON.stringify(value) ?? "";
  } catch {
    return "";
  }
}

/** The part a tool call's input and output count toward, by its ACP kind. */
function toolPart(kind: string): SessionContextKind {
  if (kind === "read") return "read";
  if (kind === "edit" || kind === "delete" || kind === "move") return "edit";
  if (kind === "execute") return "execute";
  if (kind === "search") return "search";
  if (kind === "fetch") return "fetch";
  return "tools";
}

/** A message's first line, short: what a listed entry is called. */
function firstLine(text: string): string {
  const line = text.split("\n").find((l) => l.trim() !== "") ?? "";
  const flat = line.trim().replace(/\s+/g, " ");
  return flat.length > 60 ? `${flat.slice(0, 59)}…` : flat;
}

interface Entry {
  kind: SessionContextKind;
  label: string;
  seq: number;
  chars: number;
}

/**
 * The breakdown of the session's own agent's context (labelled subagents' events are theirs)
 * from its log, oldest first.
 */
export function contextOf(records: SessionEventRecord[]): SessionContext {
  let entries: Entry[] = [];
  let since: SessionContext["since"] = "start";
  let used: number | undefined;
  let size: number | undefined;
  /** The open message of each stream (reply or thought), by message id. */
  let streams = new Map<string, Entry>();
  let calls = new Map<string, Entry & { compaction: boolean }>();
  const restart = (why: SessionContext["since"]): void => {
    entries = [];
    streams = new Map();
    calls = new Map();
    since = why;
  };
  for (const { seq, event } of records) {
    if ("agent" in event && event.agent !== undefined) continue;
    switch (event.type) {
      case "context_cleared":
        restart("clear");
        break;
      case "user_message":
        entries.push({ kind: "user", label: firstLine(event.text), seq, chars: event.text.length });
        break;
      case "agent_message_chunk":
      case "agent_thought_chunk": {
        const kind = event.type === "agent_message_chunk" ? "agent" : "thinking";
        const open = streams.get(event.messageId);
        if (open) {
          open.chars += event.text.length;
          if (open.label === "") open.label = firstLine(event.text);
        } else {
          const entry = {
            kind,
            label: firstLine(event.text),
            seq,
            chars: event.text.length,
          } as Entry;
          streams.set(event.messageId, entry);
          entries.push(entry);
        }
        break;
      }
      case "tool_call": {
        const compaction = event.tool === "compact" || event.title === COMPACTION_TITLE;
        const entry = {
          kind: compaction ? ("summary" as const) : toolPart(event.kind),
          label: firstLine(event.title),
          seq,
          chars: event.title.length + json(event.rawInput).length,
          compaction,
        };
        calls.set(event.toolCallId, entry);
        if (!compaction) entries.push(entry);
        break;
      }
      case "tool_call_update": {
        const call = calls.get(event.toolCallId);
        if (!call) break;
        if (event.title !== undefined) call.label = firstLine(event.title);
        let output = 0;
        for (const c of event.content ?? []) {
          if (c.type === "text") output += c.text.length;
          else if (c.type === "diff") output += (c.newText ?? "").length;
        }
        if (call.compaction) {
          if (event.status !== "completed") break;
          // Everything before is gone; what the agent kept is its summary.
          restart("compaction");
          if (output > 0)
            entries.push({ ...call, label: "Summary of the conversation", chars: output });
          break;
        }
        if (event.rawInput !== undefined) call.chars += json(event.rawInput).length;
        // The text the agent got back: the content, else the raw output (an MCP result's).
        call.chars += output > 0 ? output : json(event.rawOutput).length;
        break;
      }
      case "usage":
        if (event.contextUsed !== undefined) used = event.contextUsed;
        if (event.contextSize !== undefined) size = event.contextSize;
        break;
      default:
        break;
    }
  }
  return breakdown(entries, since, used, size);
}

/** The entries summed by part, scaled to what the agent reported, with the rest as `system`. */
function breakdown(
  entries: Entry[],
  since: SessionContext["since"],
  used: number | undefined,
  size: number | undefined,
): SessionContext {
  const counted = entries.map((e) => ({ ...e, tokens: tokensOf(e.chars) }));
  const total = counted.reduce((sum, e) => sum + e.tokens, 0);
  // The estimate never says more is in the context than the agent does: thinking an agent drops
  // between turns, and output it trims, aren't there any more.
  const scale = used !== undefined && total > used && total > 0 ? used / total : 1;
  const parts = new Map<SessionContextKind, { tokens: number; count: number }>();
  for (const e of counted) {
    const part = parts.get(e.kind) ?? { tokens: 0, count: 0 };
    part.tokens += e.tokens * scale;
    part.count += 1;
    parts.set(e.kind, part);
  }
  const listed = [...parts].map(([kind, p]) => ({
    kind,
    tokens: Math.round(p.tokens),
    count: p.count,
  }));
  if (used !== undefined) {
    const rest = used - listed.reduce((sum, p) => sum + p.tokens, 0);
    if (rest > 0) listed.push({ kind: "system", tokens: rest, count: 0 });
  }
  const largest: SessionContextItem[] = counted
    .toSorted((a, b) => b.tokens - a.tokens)
    .slice(0, LARGEST)
    .map((e) => ({
      kind: e.kind,
      label: e.label,
      tokens: Math.round(e.tokens * scale),
      seq: e.seq,
    }));
  const result: SessionContext = {
    since,
    parts: listed.filter((p) => p.tokens > 0).toSorted((a, b) => b.tokens - a.tokens),
    largest,
  };
  if (used !== undefined) result.used = used;
  if (size !== undefined) result.size = size;
  return result;
}
