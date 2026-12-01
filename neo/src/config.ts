// neo's settings: its part of config.json, which the daemon reads and hands over (parseHarnessConfig),
// with the NEO_* variables over it.
import type { ThinkingLevel } from "./loop/index.ts";
import { getProviders } from "@earendil-works/pi-ai/compat";
import type { SafeSearch } from "@neoworks/websearch";
import { isRecord } from "./util.ts";

const DEFAULT_MODEL = "deepseek/deepseek-flash";
export const THINKING_LEVELS: readonly ThinkingLevel[] = [
  "off",
  "minimal",
  "low",
  "medium",
  "high",
  "xhigh",
];

export interface HarnessConfig {
  provider: string;
  modelId: string;
  thinkingLevel: ThinkingLevel;
  /**
   * Whether the model takes images, overriding pi's registry (which lags behind new models).
   * Unset: what the registry says. Text-only models get a placeholder instead of each image.
   */
  images?: boolean;
  /** For web_search and web_fetch. */
  web: WebConfig;
  /**
   * Base URLs that replace the models' own, by provider (`proxy` in config.json): requests of a
   * provider's models go to a proxy that forwards them. See proxy.ts.
   */
  proxy?: Record<string, string>;
}

/** The web tools' settings: the user's to choose, never the agent's. */
export interface WebConfig {
  /** How much adult content web_search may return (see @neoworks/websearch). */
  safeSearch: SafeSearch;
  /** A SearXNG instance to search alongside the other engines. */
  searxngUrl?: string;
}

const SAFE_SEARCH: readonly SafeSearch[] = ["strict", "moderate", "off"];

function parseSafeSearch(value: string, source: string): SafeSearch {
  const level = SAFE_SEARCH.find((candidate) => candidate === value);
  if (level) return level;
  throw new Error(`${source}: safe search must be one of ${SAFE_SEARCH.join(", ")}`);
}

/**
 * The `web` object of config.json (`safeSearch`, `searxng`), overridden by NEO_SAFE_SEARCH and
 * NEO_SEARXNG_URL.
 */
function parseWeb(
  file: Record<string, unknown> | undefined,
  path: string,
  env: Record<string, string | undefined>,
): WebConfig {
  const section = file?.web;
  if (section !== undefined && !isRecord(section))
    throw new Error(`${path}: web must be an object`);
  let safeSearch: SafeSearch = "moderate";
  if (typeof section?.safeSearch === "string") {
    safeSearch = parseSafeSearch(section.safeSearch, `${path} web.safeSearch`);
  }
  if (env.NEO_SAFE_SEARCH) safeSearch = parseSafeSearch(env.NEO_SAFE_SEARCH, "NEO_SAFE_SEARCH");
  const web: WebConfig = { safeSearch };
  if (env.NEO_SEARXNG_URL) web.searxngUrl = env.NEO_SEARXNG_URL;
  else if (typeof section?.searxng === "string" && section.searxng) {
    web.searxngUrl = section.searxng;
  }
  return web;
}

/** The `proxy` object of config.json: provider → http(s) URL. */
function parseProxy(value: unknown, path: string): Record<string, string> {
  if (!isRecord(value)) throw new Error(`${path}: proxy must be an object of provider: URL`);
  const proxy: Record<string, string> = {};
  for (const [provider, url] of Object.entries(value)) {
    if (!getProviders().some((known) => known === provider)) {
      throw new Error(`${path}: proxy: unknown provider "${provider}"`);
    }
    let parsed: URL | undefined;
    if (typeof url === "string") {
      try {
        parsed = new URL(url);
      } catch {
        // reported below
      }
    }
    if (typeof url !== "string" || parsed === undefined || !/^https?:$/.test(parsed.protocol)) {
      throw new Error(`${path}: proxy.${provider} must be an http(s) URL`);
    }
    proxy[provider] = url;
  }
  return proxy;
}

function parseThinkingLevel(value: string, source: string): ThinkingLevel {
  const level = THINKING_LEVELS.find((candidate) => candidate === value);
  if (level) return level;
  throw new Error(`${source}: thinking level must be one of ${THINKING_LEVELS.join(", ")}`);
}

function parseModel(value: string, source: string): { provider: string; modelId: string } {
  const slash = value.indexOf("/");
  if (slash <= 0 || slash === value.length - 1) {
    throw new Error(`${source}: model must look like "provider/id", got "${value}"`);
  }
  return { provider: value.slice(0, slash), modelId: value.slice(slash + 1) };
}

function parseImages(value: string, source: string): boolean {
  if (["1", "true", "yes"].includes(value)) return true;
  if (["0", "false", "no"].includes(value)) return false;
  throw new Error(`${source}: expected 1 or 0, got "${value}"`);
}

/**
 * neo's settings from config.json's object (`model` = "provider/id", `thinkingLevel`, `images`,
 * `web`, `proxy`; undefined: no file), overridden by NEO_MODEL, NEO_THINKING, NEO_IMAGES,
 * NEO_SAFE_SEARCH and NEO_SEARXNG_URL. `path` names the file in errors.
 */
export function parseHarnessConfig(
  file: Record<string, unknown> | undefined,
  path: string,
  env: Record<string, string | undefined> = process.env,
): HarnessConfig {
  let model = DEFAULT_MODEL;
  let modelSource = "default model";
  let thinking = "off";
  let thinkingSource = "default thinking level";
  if (file && typeof file.model === "string") {
    model = file.model;
    modelSource = path;
  }
  if (file && typeof file.thinkingLevel === "string") {
    thinking = file.thinkingLevel;
    thinkingSource = path;
  }
  if (env.NEO_MODEL) {
    model = env.NEO_MODEL;
    modelSource = "NEO_MODEL";
  }
  if (env.NEO_THINKING) {
    thinking = env.NEO_THINKING;
    thinkingSource = "NEO_THINKING";
  }

  const config: HarnessConfig = {
    ...parseModel(model, modelSource),
    thinkingLevel: parseThinkingLevel(thinking, thinkingSource),
    web: parseWeb(file, path, env),
  };
  if (env.NEO_IMAGES) config.images = parseImages(env.NEO_IMAGES, "NEO_IMAGES");
  else if (file && typeof file.images === "boolean") config.images = file.images;
  if (file?.proxy !== undefined) config.proxy = parseProxy(file.proxy, path);
  return config;
}
