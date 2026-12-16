import { afterEach, expect, test } from "bun:test";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import type { Envelope } from "@neoworks-dev/neo-protocol/types";
import { findProjectIcon, ProjectIcons } from "../src/project-icon.ts";
import { startTestDaemon } from "../src/testing.ts";

const PNG = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3]);
const SVG = '<svg xmlns="http://www.w3.org/2000/svg"/>';
const SVELTE_TEMPLATE = '<svg xmlns="http://www.w3.org/2000/svg"><title>svelte-logo</title></svg>';

const cleanups: (() => Promise<void> | void)[] = [];
afterEach(async () => {
  for (const cleanup of cleanups.splice(0).reverse()) await cleanup();
});

/** A project folder named [name] with [files] in it. */
function project(files: Record<string, string | Uint8Array>, name = "shop"): string {
  const root = mkdtempSync(join(tmpdir(), "neo-icon-"));
  cleanups.push(() => rmSync(root, { recursive: true, force: true }));
  const dir = join(root, name);
  mkdirSync(dir);
  for (const [path, content] of Object.entries(files)) {
    mkdirSync(dirname(join(dir, path)), { recursive: true });
    writeFileSync(join(dir, path), content);
  }
  return dir;
}

test("a vector before a PNG, a PNG before an .ico", () => {
  const dir = project({
    "public/favicon.ico": PNG,
    "public/apple-touch-icon.png": PNG,
    "public/favicon.svg": SVG,
  });
  expect(findProjectIcon(dir)).toBe(join(dir, "public/favicon.svg"));
  const noVector = project({ "public/favicon.ico": PNG, "public/icon.png": PNG });
  expect(findProjectIcon(noVector)).toBe(join(noVector, "public/icon.png"));
});

test("found deep in a monorepo, under the project's own name too", () => {
  const dir = project(
    { "src/renderer/src/assets/grove-icon.svg": SVG, "README.md": "hi" },
    "grove",
  );
  expect(findProjectIcon(dir)).toBe(join(dir, "src/renderer/src/assets/grove-icon.svg"));
  const named = project({ "packaging/canopy.png": PNG }, "canopy");
  expect(findProjectIcon(named)).toBe(join(named, "packaging/canopy.png"));
});

test("another thing's picture is no icon: a third party's logo, an example's, a template's", () => {
  expect(
    findProjectIcon(
      project({
        "resources/logos/chatgpt-logo.svg": SVG,
        "examples/demo/icon.svg": SVG,
        "data/sites/linear/icon.png": PNG,
        "src/lib/assets/favicon.svg": SVELTE_TEMPLATE,
        "references/apple-1.png": PNG,
      }),
    ),
  ).toBeUndefined();
});

test("dependencies and hidden folders are left out, but .github", () => {
  const dir = project({ "node_modules/x/favicon.svg": SVG, ".cache/icon.svg": SVG });
  expect(findProjectIcon(dir)).toBeUndefined();
  const github = project({ ".github/assets/logo-black.svg": SVG });
  expect(findProjectIcon(github)).toBe(join(github, ".github/assets/logo-black.svg"));
});

test("none in an empty file or for a relative path", () => {
  expect(findProjectIcon(project({ "favicon.ico": "" }))).toBeUndefined();
  expect(findProjectIcon("some/where")).toBeUndefined();
});

test("a folder is looked in again only after a while", () => {
  let now = 0;
  const icons = new ProjectIcons(1000, () => now);
  const dir = project({});
  expect(icons.find(dir)).toBeUndefined();
  writeFileSync(join(dir, "favicon.svg"), SVG);
  expect(icons.find(dir)).toBeUndefined();
  now = 1000;
  expect(icons.find(dir)).toBe(join(dir, "favicon.svg"));
});

test("project.icon over the bus answers with asset.info, or not_found", async () => {
  const d = await startTestDaemon();
  cleanups.push(() => d.stop());
  const received: Envelope[] = [];
  const handle = d.hub.connect({ send: (frame) => received.push(JSON.parse(frame)) });
  const send = (e: unknown): void => handle.receive(JSON.stringify(e));
  send({ topic: "bus.hello", payload: { protocol: 1, client: "phone" } });

  send({
    topic: "project.icon",
    id: "1",
    payload: { cwd: project({ "public/favicon.svg": SVG }) },
  });
  send({ topic: "project.icon", id: "2", payload: { cwd: project({ "README.md": "hi" }) } });
  await Bun.sleep(20);
  const one = received.find((e) => "id" in e && e.id === "1");
  expect(one).toMatchObject({
    topic: "asset.info",
    payload: { mime: "image/svg+xml", name: "favicon.svg" },
  });
  const two = received.find((e) => "id" in e && e.id === "2");
  expect(two).toMatchObject({ topic: "bus.error", payload: { code: "not_found" } });
});
