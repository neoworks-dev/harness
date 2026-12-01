// neo with the hooks the daemon finds for it (neo.ts): real plugins of the official marketplace,
// installed under the config dir, and a project's .neo/settings.json.
import { expect, test } from "bun:test";
import { existsSync } from "node:fs";
import { cp, mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { fauxToolCall } from "@earendil-works/pi-ai";
import type { AgentSession, AgentUpdate, PromptResult } from "@neoworks-dev/neo-protocol/agent";
import { silentLogger } from "../src/log.ts";
import { createNeo } from "../src/neo.ts";
import { fakeModel, reply, TEST_CREDENTIALS, type FakeModel } from "../../neo/test/fake-model.ts";
import { tempDir } from "./helpers.ts";

const HAVE_PYTHON = Bun.which("python3") !== null;
const HAVE_RALPH_TOOLS = Bun.which("jq") !== null && Bun.which("perl") !== null;
const FIXTURES = join(import.meta.dir, "fixtures", "plugins");

/** A config dir with the fixture plugin `name` installed and enabled. */
async function withPlugin(name: string): Promise<string> {
  const home = await tempDir();
  const plugins = join(home, "neo", "plugins");
  const root = join(plugins, name);
  await cp(join(FIXTURES, name), root, { recursive: true });
  await writeFile(
    join(plugins, "installed.json"),
    JSON.stringify({
      version: 1,
      plugins: { [`${name}@official`]: { root, version: "1", installedAt: "t" } },
    }),
  );
  return home;
}

async function session(model: FakeModel, home: string, cwd: string): Promise<AgentSession> {
  const neo = createNeo(
    silentLogger,
    { XDG_CONFIG_HOME: home, HOME: home },
    { credentials: TEST_CREDENTIALS, streamFn: model.streamFn },
  );
  return neo.newSession({
    sessionId: "s1",
    cwd,
    mcpServers: [],
    requestPermission: () => Promise.resolve({ allowed: true }),
  });
}

async function run(
  session: AgentSession,
  text: string,
): Promise<{ updates: AgentUpdate[]; result: PromptResult }> {
  const updates: AgentUpdate[] = [];
  const result = await session.prompt({
    text,
    app: "cli",
    pendingEvents: [],
    onUpdate: (update) => updates.push(update),
  });
  return { updates, result };
}

const bashCall = (command: string, id = "b1"): ReturnType<typeof reply> =>
  reply([fauxToolCall("bash", { command, description: "test" }, { id })], "toolUse");

type Update<K extends AgentUpdate["type"]> = Extract<AgentUpdate, { type: K }>;

const callUpdates = (updates: AgentUpdate[]): Update<"tool_call_update">[] =>
  updates.filter((u): u is Update<"tool_call_update"> => u.type === "tool_call_update");

const outputOf = (updates: AgentUpdate[]): string =>
  callUpdates(updates)
    .flatMap((update) => update.content ?? [])
    .filter((content) => content.type === "text")
    .map((content) => content.text)
    .join("\n");

const notices = (updates: AgentUpdate[]): string[] =>
  updates.filter((u): u is Update<"notice"> => u.type === "notice").map((notice) => notice.text);

test.skipIf(!HAVE_RALPH_TOOLS)(
  "ralph-loop's real Stop hook keeps the loop going from the transcript",
  async () => {
    const home = await withPlugin("ralph-loop");
    const cwd = await tempDir();
    await mkdir(join(cwd, ".claude"), { recursive: true });
    await writeFile(
      join(cwd, ".claude", "ralph-loop.local.md"),
      `---\nactive: true\niteration: 1\nmax_iterations: 3\ncompletion_promise: "DONE"\n---\nBuild the thing`,
    );
    const model = fakeModel([
      reply("working"),
      reply("still working"),
      reply("<promise>DONE</promise>"),
    ]);
    const { updates, result } = await run(await session(model, home, cwd), "start");
    expect(result.stopReason).toBe("end_turn");
    // Twice back to work with the saved prompt, then the promise ends it.
    expect(model.requests).toHaveLength(3);
    expect(JSON.stringify(model.requests[1])).toContain("Build the thing");
    expect(notices(updates).some((text) => text.includes("Stop hook sent the agent back"))).toBe(
      true,
    );
    expect(existsSync(join(cwd, ".claude", "ralph-loop.local.md"))).toBe(false);
  },
);

test.skipIf(!HAVE_PYTHON)(
  "hookify's real scripts block a command by Claude Code's names",
  async () => {
    const home = await withPlugin("hookify");
    const cwd = await tempDir();
    await mkdir(join(cwd, ".claude"), { recursive: true });
    await writeFile(
      join(cwd, ".claude", "hookify.no-rm.local.md"),
      "---\nname: block-dangerous-rm\nenabled: true\nevent: bash\npattern: rm\\s+-rf\naction: block\n---\nDangerous rm!\n",
    );
    const model = fakeModel([
      bashCall("rm -rf build", "b1"),
      bashCall("echo fine", "b2"),
      reply("ok"),
    ]);
    const { updates, result } = await run(await session(model, home, cwd), "go");
    expect(result.stopReason).toBe("end_turn");
    const ended = callUpdates(updates)
      .map((call) => call.status)
      .filter((status) => status === "failed" || status === "completed");
    expect(ended).toEqual(["failed", "completed"]);
    expect(outputOf(updates)).toContain("Dangerous rm!");
    expect(outputOf(updates)).toContain("fine");
    // Its message is for the user too.
    expect(notices(updates).join("\n")).toContain("block-dangerous-rm");
  },
);

test("project hooks are read from .neo/settings.json", async () => {
  const cwd = await tempDir();
  await mkdir(join(cwd, ".neo"), { recursive: true });
  await writeFile(
    join(cwd, ".neo", "settings.json"),
    JSON.stringify({
      hooks: {
        PreToolUse: [
          { matcher: "Bash", hooks: [{ type: "command", command: "echo no >&2; exit 2" }] },
        ],
      },
    }),
  );
  const model = fakeModel([bashCall("touch made"), reply("ok")]);
  await run(await session(model, await tempDir(), cwd), "go");
  expect(existsSync(join(cwd, "made"))).toBe(false);
});
