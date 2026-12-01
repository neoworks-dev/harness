// /model: the models of every provider the credentials have a key for, the current one first.
import { expect, test } from "bun:test";
import type { AgentSession } from "@neoworks-dev/neo-protocol/agent";
import type { HarnessConfig } from "../src/config.ts";
import { createNeoAgent } from "../src/neo-agent.ts";
import { fakeModel, TEST_CONFIG, TEST_CREDENTIALS } from "./fake-model.ts";
import { errorMessage, tempDir } from "./helpers.ts";

async function sessionFor(
  providers: string[],
  model?: string,
  config: HarnessConfig = TEST_CONFIG,
): Promise<AgentSession> {
  // OpenRouter's live list is not reachable here: the bundled one is what these tests list.
  const offline = (): Promise<Response> => Promise.reject(new Error("offline"));
  const agent = createNeoAgent({
    config,
    credentials: { ...TEST_CREDENTIALS, providers: () => providers },
    streamFn: fakeModel([]).streamFn,
    fetch: offline,
  });
  return agent.newSession({
    sessionId: "s1",
    cwd: await tempDir(),
    mcpServers: [],
    settings: model === undefined ? undefined : { model },
  });
}

const modelOption = (
  session: AgentSession,
): { current?: string; values: { value: string; name: string }[] } => {
  const option = session.configOptions?.().find((o) => o.category === "model");
  if (!option) throw new Error("no model option");
  return option;
};

test("/model lists the models of every provider that has a credential, the current one first", async () => {
  const option = modelOption(await sessionFor(["deepseek", "openai", "openrouter"]));
  const values = option.values.map((v) => v.value);
  expect(values[0]).toBe("deepseek/deepseek-flash");
  expect(option.current).toBe("deepseek/deepseek-flash");
  expect(new Set(values).size).toBe(values.length);
  const providers = new Set(values.map((v) => v.slice(0, v.indexOf("/"))));
  expect([...providers].sort((a, b) => a.localeCompare(b))).toEqual([
    "deepseek",
    "openai",
    "openrouter",
  ]);
  // The current provider's models come before the others'.
  const lastDeepseek = values.findLastIndex((v) => v.startsWith("deepseek/"));
  const firstOther = values.findIndex((v) => !v.startsWith("deepseek/"));
  expect(lastDeepseek).toBeLessThan(firstOther);
  // An id with a slash of its own keeps its provider in front.
  expect(values).toContain("openrouter/anthropic/claude-haiku-4.5");
  expect(values).toContain("openai/gpt-4o");
  // With several providers a name says whose it is.
  const haiku = option.values.find((v) => v.value === "openrouter/anthropic/claude-haiku-4.5");
  expect(haiku?.name).toEndWith("· openrouter");
});

test("a provider without a credential is not listed, and one provider keeps plain names", async () => {
  const option = modelOption(await sessionFor(["deepseek"]));
  expect(new Set(option.values.map((v) => v.value.split("/")[0]))).toEqual(new Set(["deepseek"]));
  expect(option.values.some((v) => v.name.includes("·"))).toBe(false);
});

test("the current model stays first when it belongs to another provider or is unknown", async () => {
  const providers = ["deepseek", "openrouter"];
  const other = modelOption(await sessionFor(providers, "openrouter/anthropic/claude-haiku-4.5"));
  expect(other.current).toBe("openrouter/anthropic/claude-haiku-4.5");
  expect(other.values[0]?.value).toBe("openrouter/anthropic/claude-haiku-4.5");
  expect(other.values.filter((v) => v.value === other.current)).toHaveLength(1);
  // The provider of the current model leads even though it is not the configured one.
  expect(other.values[1]?.value.startsWith("openrouter/")).toBe(true);

  const unknown = modelOption(await sessionFor(providers, "deepseek/deepseek-v9"));
  expect(unknown.values[0]?.value).toBe("deepseek/deepseek-v9");
});

test("a listed value from another provider can be set, also when its id contains a slash", async () => {
  const providers = ["deepseek", "openai", "openrouter"];
  const session = await sessionFor(providers);
  for (const value of [
    "openrouter/anthropic/claude-haiku-4.5",
    "openai/gpt-4o",
    "deepseek/deepseek-v4-pro",
  ]) {
    await session.setConfigOption?.("model", value);
    expect(modelOption(session).current).toBe(value);
  }
  // From an openrouter-configured neo too, where bare openrouter ids contain a slash.
  const onRouter = await sessionFor(providers, undefined, {
    ...TEST_CONFIG,
    provider: "openrouter",
    modelId: "openai/gpt-4o",
  });
  expect(modelOption(onRouter).current).toBe("openrouter/openai/gpt-4o");
  await onRouter.setConfigOption?.("model", "openrouter/anthropic/claude-haiku-4.5");
  expect(modelOption(onRouter).current).toBe("openrouter/anthropic/claude-haiku-4.5");
  await onRouter.setConfigOption?.("model", "anthropic/claude-haiku-5.5"); // bare openrouter id
  expect(modelOption(onRouter).current).toBe("openrouter/anthropic/claude-haiku-5.5");
  await onRouter.setConfigOption?.("model", "openai/gpt-4o"); // explicit provider wins
  expect(modelOption(onRouter).current).toBe("openai/gpt-4o");
  const failure = await errorMessage(
    onRouter.setConfigOption?.("model", "nope/x") ?? Promise.resolve(),
  );
  expect(failure).toContain("Unknown model provider");
});
