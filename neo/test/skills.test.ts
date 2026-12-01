import { expect, test } from "bun:test";
import { SYSTEM_PROMPT, systemPrompt } from "../src/system-prompt.ts";
import { createCoreTools } from "../src/tools/core.ts";
import { createSkillTool } from "../src/tools/skill.ts";
import { errorMessage, resultText } from "./helpers.ts";

test("the system prompt lists each skill's name and description and says how to load one", () => {
  const prompt = systemPrompt([
    { name: "neoui", description: "Show UI", body: "", path: "" },
    { name: "x", description: "Other", body: "", path: "" },
  ]);
  expect(prompt.startsWith(SYSTEM_PROMPT)).toBe(true);
  expect(prompt).toContain("skill {name}");
  expect(prompt).toContain("- neoui: Show UI\n- x: Other");
  expect(systemPrompt([])).toBe(SYSTEM_PROMPT);
});

test("the skill tool returns the body; an unknown name is an error that lists the names", async () => {
  const tool = createSkillTool([
    { name: "neoui", description: "d", body: "line 1\nline 2", path: "" },
    { name: "other", description: "d", body: "x", path: "" },
  ]);
  const result = await tool.execute("t", { name: "neoui" });
  expect(resultText(result)).toBe("line 1\nline 2");
  expect(result.details).toEqual({ name: "neoui", lines: 2 });
  expect(resultText(await tool.execute("t", { name: " NeoUI " }))).toBe("line 1\nline 2");
  expect(await errorMessage(tool.execute("t", { name: "nope" }))).toBe(
    'No skill named "nope". Skills: neoui, other.',
  );
  expect(await errorMessage(createSkillTool([]).execute("t", { name: "x" }))).toContain(
    "There are no skills.",
  );
});

test("skill is one of the core tools", () => {
  const names = createCoreTools("/tmp", undefined).map((tool) => tool.name);
  expect(names).toContain("skill");
});
