import { expect, test } from "bun:test";
import { parseHarnessConfig } from "../src/config.ts";

const parse = (
  file: Record<string, unknown> | undefined,
  env: Record<string, string> = {},
): ReturnType<typeof parseHarnessConfig> => parseHarnessConfig(file, "config.json", env);

test("defaults without a config file", () => {
  expect(parse(undefined)).toEqual({
    provider: "deepseek",
    modelId: "deepseek-flash",
    thinkingLevel: "off",
    web: { safeSearch: "moderate" },
  });
});

test("the config file overrides the defaults; ids may contain slashes", () => {
  const config = parse({ model: "openrouter/anthropic/claude-x", thinkingLevel: "high" });
  expect(config.provider).toBe("openrouter");
  expect(config.modelId).toBe("anthropic/claude-x");
  expect(config.thinkingLevel).toBe("high");
});

test("the web tools' settings: config.json's web object, then the environment", () => {
  const file = { web: { safeSearch: "strict", searxng: "http://127.0.0.1:8888" } };
  expect(parse(file).web).toEqual({ safeSearch: "strict", searxngUrl: "http://127.0.0.1:8888" });
  const fromEnv = parse(file, { NEO_SAFE_SEARCH: "off", NEO_SEARXNG_URL: "http://searx.lan" });
  expect(fromEnv.web).toEqual({ safeSearch: "off", searxngUrl: "http://searx.lan" });
  expect(() => parse(file, { NEO_SAFE_SEARCH: "none" })).toThrow(
    "NEO_SAFE_SEARCH: safe search must be one of strict, moderate, off",
  );
});

test("environment variables override the config file", () => {
  const config = parse(
    { model: "openai/gpt-x", thinkingLevel: "high" },
    { NEO_MODEL: "anthropic/claude-y", NEO_THINKING: "low" },
  );
  expect(config).toMatchObject({
    provider: "anthropic",
    modelId: "claude-y",
    thinkingLevel: "low",
  });
});

test("invalid values name where they came from", () => {
  expect(() => parse(undefined, { NEO_MODEL: "nomodel" })).toThrow("NEO_MODEL");
  expect(() => parse(undefined, { NEO_THINKING: "max" })).toThrow("NEO_THINKING");
  expect(() => parse({ thinkingLevel: "bogus" })).toThrow("config.json");
});

test("images: from the config file or NEO_IMAGES, overriding pi's registry", async () => {
  expect(parse(undefined).images).toBeUndefined();
  const file = { model: "deepseek/deepseek-v4.1-flash", images: true };
  expect(parse(file).images).toBe(true);
  expect(parse(file, { NEO_IMAGES: "0" }).images).toBe(false);
  expect(() => parse(file, { NEO_IMAGES: "maybe" })).toThrow("NEO_IMAGES");

  const { resolveModel } = await import("../src/model.ts");
  expect(resolveModel("deepseek", "deepseek-v4.1-flash").input).toEqual(["text"]);
  expect(resolveModel("deepseek", "deepseek-flash").input).toEqual(["text", "image"]);
  expect(resolveModel("deepseek", "deepseek-flash", undefined, false).input).toEqual(["text"]);
  expect(resolveModel("deepseek", "deepseek-v4.1-flash", undefined, true).input).toEqual([
    "text",
    "image",
  ]);
});
