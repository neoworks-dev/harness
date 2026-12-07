// Branching a chat (session.branch): a new chat that starts knowing the conversation up to a
// message of another, so another way can be tried without losing the first. Its log is the first
// one's up to the end of that message's turn, without what tied it to the agent's own
// conversation (harness_message): the agent starts a new one, and is told the turns so far the
// way a harness that wasn't there is (see handoff.ts).
import type { SessionEvent, SessionEventRecord } from "@neoworks-dev/neo-protocol/types";

/** Events a branch leaves out: the agent's conversation handle; live, unanswered questions. */
const LEFT_OUT = new Set<SessionEvent["type"]>(["harness_message", "permission_request", "choice"]);

/**
 * The seq of the event a view item starts at: `u<seq>` for what the user said, `m-<id>` and
 * `t-<id>` for a reply or thought (its message id), `c-<id>` for a tool call. undefined when the
 * log has no such item.
 */
export function seqOfRef(records: SessionEventRecord[], ref: string): number | undefined {
  const user = /^u(\d+)$/.exec(ref);
  if (user) {
    const seq = Number(user[1]);
    return records.some((r) => r.seq === seq) ? seq : undefined;
  }
  const message = /^[mt]-(.+)$/.exec(ref)?.[1];
  const call = /^c-(.+)$/.exec(ref)?.[1];
  let found: number | undefined;
  for (const { seq, event } of records) {
    const hit =
      message !== undefined
        ? (event.type === "agent_message_chunk" || event.type === "agent_thought_chunk") &&
          event.messageId === message
        : call !== undefined && event.type === "tool_call" && event.toolCallId === call;
    if (hit) found = seq;
  }
  return found;
}

/**
 * What a branch at `seq` keeps, less what LEFT_OUT names. At what the user said: the log before
 * it, and its text to write again (`draft`). Else: the log up to the end of the turn that event
 * is in (its turn_ended; all of it when the turn hasn't ended).
 */
export function branchEvents(
  records: SessionEventRecord[],
  seq: number,
): { events: SessionEventRecord[]; draft?: string } {
  const at = records.find((r) => r.seq === seq)?.event;
  const kept = (r: SessionEventRecord): boolean => !LEFT_OUT.has(r.event.type);
  if (at?.type === "user_message") {
    return { events: records.filter((r) => r.seq < seq && kept(r)), draft: at.text };
  }
  const end = records.find((r) => r.seq >= seq && r.event.type === "turn_ended")?.seq ?? Infinity;
  return { events: records.filter((r) => r.seq <= end && kept(r)) };
}
