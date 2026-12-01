import { expect, test } from "bun:test";
import { mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { hookSources } from "../src/plugins/hooks.ts";
import { tempDir } from "./helpers.ts";

const one = (command: string): Record<string, unknown> => ({
  PreToolUse: [{ hooks: [{ type: "command", command }] }],
});

async function install(pluginsDir: string, root: string): Promise<void> {
  await writeFile(
    join(pluginsDir, "installed.json"),
    JSON.stringify({ version: 1, plugins: { "p@m": { root, version: "1", installedAt: "t" } } }),
  );
}

test("hooks come from config.json, the project's settings and enabled plugins, in that order", async () => {
  const cwd = await tempDir();
  const pluginsDir = await tempDir();
  const root = join(pluginsDir, "cache", "m", "p", "1");
  await mkdir(join(root, "hooks"), { recursive: true });
  await mkdir(join(cwd, ".neo"), { recursive: true });
  await writeFile(join(root, "hooks", "hooks.json"), JSON.stringify({ hooks: one("plugin-hook") }));
  await install(pluginsDir, root);
  await writeFile(
    join(cwd, ".neo", "settings.json"),
    JSON.stringify({ hooks: one("project-hook") }),
  );
  const sources = hookSources(cwd, { config: one("user-hook"), plugins: pluginsDir });
  expect(sources.map(({ value, source }) => [value, source])).toEqual([
    [one("user-hook"), "the hooks of config.json"],
    [one("project-hook"), ".neo/settings.json"],
    [one("plugin-hook"), "plugin p@m"],
  ]);
  expect(sources[2]?.plugin).toMatchObject({ id: "p@m", root });
});

test("a plugin's manifest may declare hooks inline or by path", async () => {
  const pluginsDir = await tempDir();
  const root = join(pluginsDir, "p");
  await mkdir(join(root, ".claude-plugin"), { recursive: true });
  await mkdir(join(root, "extra"), { recursive: true });
  const inline = { Stop: [{ hooks: [{ type: "command", command: "inline" }] }] };
  await writeFile(
    join(root, ".claude-plugin", "plugin.json"),
    JSON.stringify({ name: "p", hooks: ["./extra/more.json", inline] }),
  );
  await writeFile(join(root, "extra", "more.json"), JSON.stringify({ hooks: one("by-path") }));
  await install(pluginsDir, root);
  const sources = hookSources(await tempDir(), { plugins: pluginsDir });
  expect(sources.map((source) => source.value)).toEqual([one("by-path"), inline]);
});

test("no hooks anywhere is no sources", async () => {
  expect(hookSources(await tempDir(), {})).toEqual([]);
});
