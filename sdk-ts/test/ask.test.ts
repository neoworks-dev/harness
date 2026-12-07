// An app asking the user a question: client.ask waits for the answer of whichever client gives it.
import { describe, expect, test } from "bun:test";
import type { PermissionOption, SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { type Client, DisconnectedError } from "../src/index.ts";
import { cleanupAfterEach } from "./support/cleanup.ts";
import { connectTo, startDaemon } from "./support/real-daemon.ts";
import { rejection, until } from "./support/wait.ts";

const later = cleanupAfterEach();

const OPTIONS: PermissionOption[] = [
  { id: "allow", name: "Allow", kind: "allow_once" },
  { id: "deny", name: "Deny", kind: "reject_once" },
];

type PermissionRequest = Extract<SessionEvent, { type: "permission_request" }>;

interface Rig {
  app: Client;
  user: Client;
  session: string;
  asking: () => number | undefined;
  open: () => PermissionRequest;
}

async function rig(): Promise<Rig> {
  const daemon = await startDaemon(later);
  // A short reply timeout: a question must wait longer than any request does.
  const app = await connectTo(later, daemon, {
    client: "kit",
    presence: { app: "kit", kind: "app", title: "Kit", open: true },
    requestTimeoutMs: 50,
  });
  const user = await connectTo(later, daemon, { client: "phone" });
  const { id: session } = await user.createSession();
  const asking = (): number | undefined => daemon.sessions.info(session)?.asking;
  const open = (): PermissionRequest => {
    const request = daemon.store
      .read(session)
      .map((record) => record.event)
      .findLast((event) => event.type === "permission_request");
    if (request?.type !== "permission_request") throw new Error("nothing is asked");
    return request;
  };
  return { app, user, session, asking, open };
}

describe("ask", () => {
  test("waits for the user as long as it takes and resolves with the option they picked", async () => {
    const { app, user, session, asking, open } = await rig();
    const answered = app.ask({ session, title: "Click Buy?", options: OPTIONS });
    await until(() => asking() === 1, "the question to be open");
    // Longer than the reply timeout: this isn't a request that gives up.
    await Bun.sleep(120);
    const { id } = open();
    await user.action(session, `p-${id}`, "neo.permit", { id, option: "allow" });
    expect(await answered).toBe("allow");
    expect(asking()).toBeUndefined();
  });

  test("aborting withdraws the question and resolves with nothing", async () => {
    const { app, session, asking } = await rig();
    const abort = new AbortController();
    const answered = app.ask(
      { session, title: "Click Buy?", options: OPTIONS },
      { signal: abort.signal },
    );
    await until(() => asking() === 1, "the question to be open");
    abort.abort();
    expect(await answered).toBeUndefined();
    expect(asking()).toBeUndefined();
    // Already aborted: nothing is sent.
    expect(
      await app.ask({ session, title: "Again?", options: OPTIONS }, { signal: abort.signal }),
    ).toBeUndefined();
    expect(asking()).toBeUndefined();
  });

  test("closing the client withdraws what it asked, and the ask rejects", async () => {
    const { app, session, asking } = await rig();
    const answered = app.ask({ session, title: "Click Buy?", options: OPTIONS });
    await until(() => asking() === 1, "the question to be open");
    const closing = app.close();
    expect(await rejection(answered)).toBeInstanceOf(DisconnectedError);
    await closing;
    await until(() => asking() === undefined, "the question to be withdrawn");
  });

  test("cancelling the session's turn declines it", async () => {
    const { app, user, session, asking } = await rig();
    const answered = app.ask({ session, title: "Click Buy?", options: OPTIONS });
    await until(() => asking() === 1, "the question to be open");
    await user.cancel(session);
    expect(await answered).toBeUndefined();
    expect(asking()).toBeUndefined();
  });
});
