// Which key a provider's requests go with (credentials.ts) and where the accounts are (paths.ts).
// Everything runs on temp auth files and a cleared environment: never the real ~/.pi or
// ~/.local/share/neo.
import { expect, test } from "bun:test";
import { mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import type { OAuthRefresher } from "../src/accounts.ts";
import { type CredentialOptions, createCredentials, type Credentials } from "../src/credentials.ts";
import { authPaths, neoConfigDir } from "../src/paths.ts";
import { tempDir } from "./helpers.ts";

const FAR = Date.now() + 3_600_000;
const api = (key: string): unknown => ({ type: "api_key", key });
const oauth = (expires: number, access = "a"): unknown => ({
  type: "oauth",
  access,
  refresh: "r",
  expires,
});
/** Only these have a refresher, as if pi-ai's registry held just them. */
const KNOWN_LOGINS = new Set(["openai-codex", "github-copilot"]);
const oauthProvider = (id: string): OAuthRefresher | undefined =>
  KNOWN_LOGINS.has(id) ? ({} as OAuthRefresher) : undefined;

/**
 * Runs `body` with process.env holding only `vars` (pi-ai reads provider keys from it). One dummy
 * entry stays so that bun does not fall back to reading /proc/self/environ.
 */
async function withEnv<T>(vars: Record<string, string>, body: () => Promise<T>): Promise<T> {
  const saved = { ...process.env };
  for (const name of Object.keys(process.env)) delete process.env[name];
  Object.assign(process.env, { HARNESS_TEST: "1", ...vars });
  try {
    return await body();
  } finally {
    for (const name of Object.keys(process.env)) delete process.env[name];
    Object.assign(process.env, saved);
  }
}

/** Credentials over an accounts file and pi's holding the given content (undefined: no file). */
async function credentialsWith(
  neo: unknown,
  pi: unknown,
  extra: Partial<CredentialOptions> = {},
): Promise<Credentials & { authPath: string; piAuthPath: string }> {
  const dir = await tempDir();
  const authPath = join(dir, "neo", "auth.json");
  const piAuthPath = join(dir, "pi", "auth.json");
  await mkdir(join(dir, "neo"));
  await mkdir(join(dir, "pi"));
  if (neo !== undefined) await writeFile(authPath, JSON.stringify(neo));
  if (pi !== undefined) await writeFile(piAuthPath, JSON.stringify(pi));
  const credentials = createCredentials({ authPath, piAuthPath, provider: "deepseek", ...extra });
  return { ...credentials, authPath, piAuthPath };
}

const key = async (credentials: Credentials, provider = "deepseek"): Promise<string | undefined> =>
  (await credentials.resolve(provider))?.apiKey;

test("a key: the provider's env var, NEO_API_KEY, neo's accounts file, then pi's", async () => {
  const files = { neo: { deepseek: api("from-neo-auth") }, pi: { deepseek: api("from-pi-auth") } };
  await withEnv({}, async () => {
    const withApiKey = await credentialsWith(files.neo, files.pi, { apiKey: "from-neo-env" });
    expect(await key(withApiKey)).toBe("from-neo-env");
    process.env.DEEPSEEK_API_KEY = "from-provider-env";
    expect(await key(withApiKey)).toBe("from-provider-env");
    delete process.env.DEEPSEEK_API_KEY;
    expect(await key(await credentialsWith(files.neo, files.pi))).toBe("from-neo-auth");
    expect(await key(await credentialsWith(undefined, files.pi))).toBe("from-pi-auth");
  });
});

test("OAuth logins count in either file; one pi-ai can't use falls through to the next source", async () => {
  await withEnv({}, async () => {
    const codex = (token: string): unknown => ({ "openai-codex": oauth(FAR, token) });
    const both = await credentialsWith(codex("neo-token"), codex("pi-token"));
    expect(await key(both, "openai-codex")).toBe("neo-token");
    expect(await key(await credentialsWith(undefined, codex("pi-token")), "openai-codex")).toBe(
      "pi-token",
    );
    // pi-ai has no OAuth provider for deepseek.
    const unknown = await credentialsWith({ deepseek: oauth(FAR) }, { deepseek: api("pi-key") });
    expect(await key(unknown)).toBe("pi-key");
  });
});

test("a Copilot login is its token, and sends requests to the base URL its token names", async () => {
  const token = "tid=1;exp=2;proxy-ep=proxy.business.githubcopilot.com";
  await withEnv({}, async () => {
    const credentials = await credentialsWith({ "github-copilot": oauth(FAR, token) }, undefined);
    const account = await credentials.resolve("github-copilot");
    expect(account?.apiKey).toBe(token);
    const model = { baseUrl: "https://api.githubcopilot.com" } as Parameters<
      NonNullable<NonNullable<typeof account>["adjustModel"]>
    >[0];
    expect(account?.adjustModel?.(model).baseUrl).toBe("https://api.business.githubcopilot.com");
  });
});

test("a login that can't be refreshed rejects, telling the user to log in again", async () => {
  const deps = {
    oauthProvider: () => ({
      refresh: () => Promise.reject(new Error("invalid_grant")),
      toAuth: () => Promise.resolve({ apiKey: "unused" }),
    }),
  };
  await withEnv({}, async () => {
    const credentials = await credentialsWith(
      { "openai-codex": oauth(Date.now() - 1000) },
      undefined,
      {
        deps,
      },
    );
    const failure = await credentials.resolve("openai-codex").then(
      () => "",
      (error: unknown) => (error instanceof Error ? error.message : String(error)),
    );
    expect(failure).toContain("Log in again");
  });
});

test("malformed entries and files are skipped", async () => {
  await withEnv({}, async () => {
    const entries = { deepseek: { key: "no-type" }, other: { type: "api_key", key: "k" } };
    expect(await key(await credentialsWith(entries, entries))).toBeUndefined();
    const broken = await credentialsWith(undefined, undefined);
    await writeFile(broken.authPath, "not json");
    await writeFile(broken.piAuthPath, "[1, 2]");
    expect(await key(broken)).toBeUndefined();
    expect(broken.list()).toEqual([]);
  });
});

test("the accounts files are read per call", async () => {
  await withEnv({}, async () => {
    const credentials = await credentialsWith(undefined, undefined);
    expect(await key(credentials)).toBeUndefined();
    await writeFile(credentials.authPath, JSON.stringify({ deepseek: api("late") }));
    expect(await key(credentials)).toBe("late");
  });
});

test("providers with a credential: env var, NEO_API_KEY for its provider, our file, pi's file", async () => {
  const credentials = await credentialsWith(
    {
      openai: api("sk-ours"),
      "openai-codex": oauth(1), // expired, still counts: it refreshes on use
      anthropic: oauth(FAR), // pi-ai has no login flow for it here
      "no-such-provider": api("x"),
      groq: { type: "api_key", key: "" }, // not a usable entry
    },
    { openai: api("sk-pi"), xai: api("xai-pi"), "github-copilot": oauth(FAR) },
    { apiKey: "from-neo-api-key", deps: { oauthProvider } },
  );
  const found = await withEnv({ OPENROUTER_API_KEY: "or-key", MISTRAL_API_KEY: "m" }, () =>
    Promise.resolve(credentials.list()),
  );
  expect(found).toEqual([
    { provider: "deepseek", source: "config" },
    { provider: "github-copilot", source: "pi" },
    { provider: "mistral", source: "env" },
    { provider: "openai", source: "neo" },
    { provider: "openai-codex", source: "neo" },
    { provider: "openrouter", source: "env" },
    { provider: "xai", source: "pi" },
  ]);
});

test("NEO_API_KEY is listed for the configured provider only, and missing files for nobody", async () => {
  const credentials = await credentialsWith(undefined, undefined, {
    apiKey: "k",
    provider: "openai",
  });
  expect(await withEnv({}, () => Promise.resolve(credentials.providers()))).toEqual(["openai"]);
  const bare = await credentialsWith(undefined, undefined);
  expect(await withEnv({}, () => Promise.resolve(bare.providers()))).toEqual([]);
});

test("the missing key message names the env vars and the accounts file", () => {
  const credentials = createCredentials({ authPath: "/data/auth.json", piAuthPath: "/pi.json" });
  const message = credentials.missing("deepseek");
  expect(message).toContain("DEEPSEEK_API_KEY");
  expect(message).toContain("NEO_API_KEY");
  expect(message).toContain("/data/auth.json");
});

test("the accounts file lives in the daemon's data dir; NEO_AUTH and NEO_PI_AUTH move them", () => {
  const authPath = (env: Record<string, string>): string =>
    authPaths({ HOME: "/h", ...env }).authPath;
  expect(authPath({})).toBe("/h/.local/share/neo/auth.json");
  expect(authPath({ XDG_DATA_HOME: "/x" })).toBe("/x/neo/auth.json");
  expect(authPath({ XDG_DATA_HOME: "/x", NEO_DATA_DIR: "/d" })).toBe("/d/auth.json");
  expect(authPath({ NEO_DATA_DIR: "/d", NEO_AUTH: "/a.json" })).toBe("/a.json");
  expect(authPaths({ HOME: "/h" }).piAuthPath).toBe("/h/.pi/agent/auth.json");
  expect(authPaths({ HOME: "/h", NEO_PI_AUTH: "/p.json" }).piAuthPath).toBe("/p.json");
});

test("XDG_CONFIG_HOME moves the config dir", () => {
  expect(neoConfigDir({ HOME: "/h" })).toBe("/h/.config/neo");
  expect(neoConfigDir({ HOME: "/h", XDG_CONFIG_HOME: "/x" })).toBe("/x/neo");
});
