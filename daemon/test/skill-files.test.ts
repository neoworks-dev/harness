// Skills as the daemon reads them for neo (plugins/skills.ts).
import { expect, test } from "bun:test";
import { mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { loadSkills, parseSkill, type SkillDirs } from "../src/plugins/skills.ts";
import { tempDir } from "./helpers.ts";

async function skill(dir: string, folder: string, text: string): Promise<void> {
  await mkdir(join(dir, folder), { recursive: true });
  await writeFile(join(dir, folder, "SKILL.md"), text);
}

const doc = (name: string, description: string, body: string): string =>
  `---\nname: ${name}\ndescription: ${description}\n---\n\n${body}\n`;

test("parseSkill reads the frontmatter, quoted or not, and leaves the body", () => {
  expect(parseSkill(doc("a", "Does a thing", "# A\n\ntext"), "dir")).toEqual({
    name: "a",
    description: "Does a thing",
    body: "# A\n\ntext",
  });
  expect(parseSkill("---\nname: \"q\"\ndescription: 'when: needed'\n---\nbody", "dir")).toEqual({
    name: "q",
    description: "when: needed",
    body: "body",
  });
});

test("parseSkill names a skill after its directory, and skips one with no description or frontmatter", () => {
  expect(parseSkill("---\ndescription: d\n---\nb", "folder")?.name).toBe("folder");
  expect(parseSkill("---\nname: x\n---\nb", "x")).toBeUndefined();
  expect(parseSkill("just text", "x")).toBeUndefined();
});

test("a long description is cut", () => {
  const long = "word ".repeat(200);
  const description = parseSkill(doc("a", long, "b"), "a")?.description ?? "";
  expect(description.length).toBeLessThanOrEqual(400);
  expect(description.endsWith("…")).toBe(true);
});

test("skills come from the user's and the project's directories; the project's win by name", async () => {
  const root = await tempDir();
  const dirs: SkillDirs = { user: join(root, "user") };
  const cwd = join(root, "project");
  await skill(dirs.user, "neoui", doc("neoui", "user neoui", "one"));
  await skill(dirs.user, "other", doc("other", "user other", "two"));
  await skill(join(cwd, ".neo", "skills"), "mine", doc("mine", "project only", "three"));
  await skill(join(cwd, ".neo", "skills"), "other", doc("other", "project other", "four"));
  await skill(dirs.user, "broken", "no frontmatter");

  const skills = loadSkills(cwd, dirs);
  expect(skills.map((s) => [s.name, s.description, s.body])).toEqual([
    ["neoui", "user neoui", "one"],
    ["other", "project other", "four"],
    ["mine", "project only", "three"],
  ]);
  expect(skills[0]?.path).toBe(join(dirs.user, "neoui", "SKILL.md"));
});

test("missing directories are no skills, and without directories there are none", async () => {
  const root = await tempDir();
  expect(loadSkills(root, { user: join(root, "b") })).toEqual([]);
  expect(loadSkills(root, undefined)).toEqual([]);
});
