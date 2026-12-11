// An app telling the session's agent something: client.message queues it as a message to main
// from the app, wakes the idle agent, and is refused past its rate.
import { describe, expect, test } from "bun:test";
import type { SessionEvent } from "@neoworks-dev/neo-protocol/types";
import { type Client, NeoError } from "../src/index.ts";
import { cleanupAfterEach } from "./support/cleanup.ts";
import { connectTo, startDaemon } from "./support/real-daemon.ts";
import { rejection, until } from "./support/wait.ts";

const later = cleanupAfterEach();

async function rig(): Promise<{
  app: Client;
  session: string;
  messages: () => Extract<SessionEvent, { type: "agent_message" }>[];
  turns: () => number;
}> {
  const daemon = await startDaemon(later);
  const app = await connectTo(later, daemon, {
    client: "kit",
    presence: { app: "kit", kind: "app", title: "Kit", open: true },
  });
  const user = await connectTo(later, daemon, { client: "phone" });
  const { id: session } = await user.createSession();
  const events = (): SessionEvent[] => daemon.store.read(session).map((record) => record.event);
  return {
    app,
    session,
    messages: () =>
      events().filter(
        (event): event is Extract<SessionEvent, { type: "agent_message" }> =>
          event.type === "agent_message",
      ),
    turns: () => events().filter((event) => event.type === "turn_ended").length,
  };
}

describe("message", () => {
  test("tells the session's agent as the app and wakes it with a turn of its own", async () => {
    const { app, session, messages, turns } = await rig();
    await app.message("The customer replied.", { session });
    expect(messages()).toEqual([
      { type: "agent_message", from: "kit", to: "main", text: "The customer replied." },
    ]);
    await until(() => turns() === 1, "the agent's turn on the message");
  });

  test("past 6 a minute it rejects with a bad_request that says why", async () => {
    const { app, session, messages } = await rig();
    for (let i = 0; i < 6; i++) await app.message(`reply ${i}`, { session });
    const refused = await rejection(app.message("one too many", { session }));
    expect(refused).toBeInstanceOf(NeoError);
    expect(refused).toMatchObject({ code: "bad_request" });
    expect((refused as Error).message).toContain("in the last minute");
    expect(messages()).toHaveLength(6);
  });

  test("an app the connection didn't register is refused", async () => {
    const { app, session } = await rig();
    const refused = await rejection(app.message("hi", { session, app: "other" }));
    expect(refused).toMatchObject({ code: "bad_request" });
  });
});
