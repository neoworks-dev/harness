// Search over every session's conversation (session.search): what the user said, the agent's
// replies and the tool calls' titles, in a full-text index of its own (search.db next to the
// sessions). The agent's replies arrive as chunks that split words; the index holds each reply
// whole, joined from its chunks, so a word is found wherever the stream cut it. The index is
// derived: deleted, it is built again from the sessions (backfill), and it never changes them.
import { Database } from "bun:sqlite";
import type { SessionEventRecord, SessionSearchHit } from "@neoworks-dev/neo-protocol/types";
import type { SessionStore } from "./store.ts";

/** The event types the index reads; chunks of a reply are joined until another one comes. */
const INDEXED = ["user_message", "agent_message_chunk", "tool_call", "turn_ended"] as const;

const SCHEMA = `
  CREATE VIRTUAL TABLE IF NOT EXISTS texts USING fts5(
    body, session UNINDEXED, seq UNINDEXED, kind UNINDEXED, ts UNINDEXED,
    tokenize = 'unicode61 remove_diacritics 2'
  );
  CREATE TABLE IF NOT EXISTS indexed (session TEXT PRIMARY KEY, seq INTEGER NOT NULL) STRICT;
`;

/** A reply being joined from its chunks. */
interface Pending {
  /** Its first chunk's, where a hit opens the chat. */
  seq: number;
  /** Its latest chunk's. */
  last: number;
  ts: number;
  text: string;
}

export type SearchKind = SessionSearchHit["kind"];

/**
 * The words of `query` as an FTS5 query: each a prefix (`kotl` finds Kotlin), all of them needed.
 * Quotes keep the user's characters from being read as FTS5 syntax. Empty when nothing is left.
 */
export function ftsQuery(query: string): string {
  return query
    .split(/\s+/)
    .map((word) => word.replace(/"/g, "").trim())
    .filter((word) => word !== "")
    .map((word) => `"${word}"*`)
    .join(" ");
}

export class SearchIndex {
  private readonly db: Database;
  private readonly pending = new Map<string, Pending>();
  private closed = false;

  constructor(path: string) {
    this.db = new Database(path, { create: true });
    this.db.run("PRAGMA journal_mode = WAL");
    this.db.run(SCHEMA);
  }

  /** Takes an event as it is appended to a session. */
  take(record: SessionEventRecord): void {
    const { session, seq, ts, event } = record;
    switch (event.type) {
      case "agent_message_chunk": {
        const open = this.pending.get(session);
        if (open) {
          open.text += event.text;
          open.last = seq;
        } else {
          this.pending.set(session, { seq, last: seq, ts, text: event.text });
        }
        return;
      }
      case "user_message":
        this.flush(session);
        this.insert(session, seq, seq, ts, "user", event.text);
        return;
      case "tool_call":
        this.flush(session);
        this.insert(session, seq, seq, ts, "tool", event.title);
        return;
      case "turn_ended":
        // The reply so far is whole.
        this.flush(session);
        return;
      default:
    }
  }

  /**
   * Follows `store`: what it logged before (backfill), then each event as it is appended. Events
   * that come while the backfill runs wait for it, so a session's older texts are never skipped.
   * Returns what stops following.
   */
  follow(store: SessionStore): () => void {
    let waiting: SessionEventRecord[] | undefined = [];
    const stop = store.onAppend((record) => {
      if (waiting) waiting.push(record);
      else this.take(record);
    });
    void this.backfill(store).finally(() => {
      const held = waiting ?? [];
      waiting = undefined;
      if (this.closed) return;
      for (const record of held) {
        if (record.seq > this.indexedUpTo(record.session)) this.take(record);
      }
    });
    return stop;
  }

  /**
   * Indexes what the sessions logged before the index knew them (a first run, or a deleted
   * index), one session at a time, yielding between them so the daemon keeps answering.
   */
  async backfill(store: SessionStore): Promise<void> {
    for (const { id } of store.listSessions()) {
      // The daemon stopped meanwhile (its databases are closed): the rest waits for its next start.
      if (this.closed) return;
      try {
        const done = this.indexedUpTo(id);
        const records = store.readTypes(id, [...INDEXED]).filter((r) => r.seq > done);
        if (records.length > 0) {
          this.db.transaction(() => {
            for (const record of records) this.take(record);
            this.flush(id);
          })();
        }
      } catch (err) {
        if (this.closed) return;
        throw err;
      }
      await new Promise((resolve) => setTimeout(resolve, 0));
    }
  }

  /** The best matches of `query`, at most `limit`, each with a snippet around what matched. */
  search(query: string, limit = 50, session?: string): SessionSearchHit[] {
    const match = ftsQuery(query);
    if (match === "") return [];
    const select = `SELECT session, seq, kind, ts, snippet(texts, 0, '[', ']', '…', 12) AS snippet FROM texts`;
    const order = "ORDER BY bm25(texts), ts DESC LIMIT ?";
    type Row = { session: string; seq: number; kind: SearchKind; ts: number; snippet: string };
    const rows =
      session === undefined
        ? this.db
            .query<Row, [string, number]>(`${select} WHERE texts MATCH ? ${order}`)
            .all(match, limit)
        : this.db
            .query<Row, [string, string, number]>(
              `${select} WHERE texts MATCH ? AND session = ? ${order}`,
            )
            .all(match, session, limit);
    return rows.map((r) => ({
      session: r.session,
      seq: Number(r.seq),
      kind: r.kind,
      ts: Number(r.ts),
      snippet: r.snippet,
    }));
  }

  /** A session was deleted: its texts go too. */
  forget(session: string): void {
    this.pending.delete(session);
    this.db.run("DELETE FROM texts WHERE session = ?", [session]);
    this.db.run("DELETE FROM indexed WHERE session = ?", [session]);
  }

  close(): void {
    this.closed = true;
    this.db.close();
  }

  private indexedUpTo(session: string): number {
    return (
      this.db
        .query<{ seq: number }, [string]>("SELECT seq FROM indexed WHERE session = ?")
        .get(session)?.seq ?? 0
    );
  }

  private flush(session: string): void {
    const open = this.pending.get(session);
    if (!open) return;
    this.pending.delete(session);
    if (open.text.trim() !== "")
      this.insert(session, open.seq, open.last, open.ts, "agent", open.text);
  }

  /**
   * Indexes one text found at `seq`, and marks the session as indexed through `upTo`. Only a
   * written text moves the mark: a reply still being joined when the daemon stops is read again
   * by the next backfill, from its first chunk.
   */
  private insert(
    session: string,
    seq: number,
    upTo: number,
    ts: number,
    kind: SearchKind,
    body: string,
  ): void {
    this.db.run("INSERT INTO texts (body, session, seq, kind, ts) VALUES (?, ?, ?, ?, ?)", [
      body,
      session,
      seq,
      kind,
      ts,
    ]);
    this.db.run(
      "INSERT INTO indexed (session, seq) VALUES (?, ?) ON CONFLICT(session) DO UPDATE SET seq = excluded.seq",
      [session, upTo],
    );
  }
}
