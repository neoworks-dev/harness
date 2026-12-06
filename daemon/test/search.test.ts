import { afterEach, expect, test } from "bun:test";
import type { SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { ftsQuery, SearchIndex } from "../src/search.ts";
import { SessionStore } from "../src/store.ts";

const cleanups: (() => void)[] = [];
afterEach(() => {
  for (const cleanup of cleanups.splice(0)) cleanup();
});

function setup(): { store: SessionStore; index: SearchIndex } {
  const store = new SessionStore(":memory:");
  const index = new SearchIndex(":memory:");
  cleanups.push(() => {
    index.close();
    store.close();
  });
  return { store, index };
}

const user = (text: string): SessionEvent => ({ type: "user_message", app: "test", text });
const chunk = (text: string): SessionEvent => ({
  type: "agent_message_chunk",
  messageId: "m",
  text,
});
const ended: SessionEvent = { type: "turn_ended", stopReason: "end_turn" };
const settle = (): Promise<unknown> => new Promise((resolve) => setTimeout(resolve, 5));

test("a reply is found whole, though its chunks split the word", async () => {
  const { store, index } = setup();
  index.follow(store);
  await settle();
  const s = store.createSession({ id: "a", cwd: "/w" }).id;
  store.append(s, user("port the widget"));
  store.append(s, chunk("I wrote it in Kot"));
  store.append(s, chunk("lin with Glance."));
  store.append(s, ended);
  const hits = index.search("kotlin glance");
  expect(hits).toHaveLength(1);
  expect(hits[0]).toMatchObject({ session: s, kind: "agent", seq: 2 });
  expect(hits[0]?.snippet).toContain("[Kotlin]");
  expect(index.search("widg")[0]).toMatchObject({ kind: "user", seq: 1 });
});

test("what was logged before the index existed is found, and nothing twice", async () => {
  const { store, index } = setup();
  const s = store.createSession({ id: "b", cwd: "/w" }).id;
  store.append(s, user("deploy the daemon"));
  store.append(s, {
    type: "tool_call",
    toolCallId: "t1",
    title: "Run bun test daemon",
    kind: "execute",
    status: "completed",
  });
  index.follow(store);
  await settle();
  store.append(s, user("and the daemon again"));
  expect(
    index
      .search("daemon")
      .map((h) => h.kind)
      .sort(),
  ).toEqual(["tool", "user", "user"]);
  // A second backfill finds everything indexed already.
  await index.backfill(store);
  expect(index.search("daemon")).toHaveLength(3);
});

test("a session's texts go with it, and a search can stay in one session", async () => {
  const { store, index } = setup();
  index.follow(store);
  await settle();
  const a = store.createSession({ id: "a", cwd: "/w" }).id;
  const b = store.createSession({ id: "b", cwd: "/w" }).id;
  store.append(a, user("apples"));
  store.append(b, user("apples too"));
  expect(index.search("apples", 50, b).map((h) => h.session)).toEqual([b]);
  index.forget(a);
  expect(index.search("apples").map((h) => h.session)).toEqual([b]);
});

test("the user's words are words, not search syntax", () => {
  expect(ftsQuery(' kot "lin  OR ')).toBe('"kot"* "lin"* "OR"*');
  expect(ftsQuery("   ")).toBe("");
});
