// A project's own picture (project.icon), so a client can tell projects apart at a glance: the
// favicon, app icon or logo the folder already has, wherever it keeps it. The folder is walked a
// few levels down (dependencies, builds and hidden folders left out) and every file named like an
// icon is scored: the brand's own name over a generic one, a vector over a big PNG over a small one
// over an .ico, near the top over deep down, an assets folder over docs or tests.
import { readFileSync, readdirSync, statSync } from "node:fs";
import { basename, extname, isAbsolute, join, relative } from "node:path";

/** Folders never looked in: dependencies, builds, caches. Hidden ones are skipped too, but .github. */
const SKIP = new Set([
  "node_modules",
  "target",
  "build",
  "dist",
  "out",
  "vendor",
  "venv",
  "coverage",
  "tmp",
  "__pycache__",
  "Pods",
  "DerivedData",
]);
const MAX_DEPTH = 6;
const MAX_DIRS = 3000;
/** Bigger than this isn't an icon. */
const MAX_BYTES = 1_000_000;
const EXTENSIONS = new Map([
  [".svg", 30],
  [".png", 20],
  [".webp", 15],
  [".ico", 5],
]);
/** Where a picture of the project's own is kept: a point more in these. */
const ASSET_DIRS = new Set([
  "public",
  "static",
  "assets",
  "resources",
  "branding",
  "images",
  "img",
  ".github",
  "app",
]);
/** Where pictures are of something else: examples, tests, generated docs, collected data. */
const ELSEWHERE =
  /(^|\/)(docs?\/book|tests?|__tests__|fixtures?|examples?|samples?|e2e|stories|third[-_]?party|data|media|references?|refs|screenshots|mocks?)(\/|$)/i;

/** Words that make a name an icon's; a name is these, the project's name, sizes and variants. */
const ICON_WORDS =
  /^(favicon|icon|logo|logomark|mark|app[-_]?icon|apple[-_]touch[-_]icon|ic[-_]launcher|android[-_]chrome)$/;
const NOISE =
  /^(\d+(x\d+)?|playstore|round|square|foreground|black|dark|light|white|color|colour|mono|full|small|large|default|main|precomposed)$/;

function words(name: string): string[] {
  return name
    .toLowerCase()
    .split(/[-_. @]+/)
    .filter((w) => w.length > 0);
}

/**
 * How good a file is as [project]'s picture, or undefined when it isn't one: every word of its name
 * an icon word, a size, a variant or the project's own name, with one icon word at least or the
 * project's name.
 */
export function iconScore(path: string, size: number, project: string): number | undefined {
  const ext = extname(path).toLowerCase();
  const kind = EXTENSIONS.get(ext);
  if (kind === undefined) return undefined;
  const name = basename(path, extname(path));
  const own = new Set(words(project));
  const parts = words(name);
  let iconWord = false;
  let ownName = false;
  let score = kind;
  for (const part of parts) {
    if (ICON_WORDS.test(part) || part === "launcher") {
      iconWord = true;
    } else if (own.has(part)) {
      ownName = true;
    } else if (!NOISE.test(part) && part !== "apple" && part !== "touch") {
      return undefined;
    }
  }
  if (!iconWord && !ownName) return undefined;
  if (ownName) score += 25;
  if (parts.includes("favicon") || parts.includes("icon") || parts.includes("launcher"))
    score += 10;
  // White marks vanish on a light tile; foregrounds lack their background.
  if (parts.includes("white") || parts.includes("foreground")) score -= 12;
  // A bigger PNG draws better; the number in the name, else its bytes, say how big.
  if (ext !== ".svg") {
    const px = Math.max(
      0,
      ...parts.map((p) => Number.parseInt(p, 10)).filter((n) => !Number.isNaN(n)),
    );
    score += px > 0 ? Math.min(px, 512) / 64 : Math.min(size, 64_000) / 8_000;
  }
  const dirs = path.split("/").slice(0, -1);
  score -= dirs.length * 3;
  if (dirs.some((d) => ASSET_DIRS.has(d.toLowerCase()))) score += 6;
  if (ELSEWHERE.test(path)) score -= 40;
  // Below this it is more likely another thing's picture (a demo's, a test's) than none at all.
  return score > 0 ? score : undefined;
}

/**
 * Marks of the pictures a framework's template starts a project with: the same in every project
 * made from it, so they tell nothing apart.
 */
const TEMPLATE_MARKS = [
  "<title>svelte-logo</title>", // SvelteKit
  "#61DAFB", // create-react-app's React logo
  "#41B883", // Vue's
];

function fromTemplate(path: string): boolean {
  if (extname(path).toLowerCase() !== ".svg") return false;
  try {
    const text = readFileSync(path, "utf8");
    return TEMPLATE_MARKS.some((mark) => text.includes(mark));
  } catch {
    return true;
  }
}

/** The path of [cwd]'s picture, or undefined when it has none. */
export function findProjectIcon(cwd: string): string | undefined {
  if (!isAbsolute(cwd)) return undefined;
  const project = basename(cwd.replace(/\/+$/, ""));
  let best: { path: string; score: number } | undefined;
  let visited = 0;
  const walk = (dir: string, depth: number): void => {
    if (depth > MAX_DEPTH || visited >= MAX_DIRS) return;
    visited++;
    let entries;
    try {
      entries = readdirSync(dir, { withFileTypes: true });
    } catch {
      return;
    }
    for (const entry of entries) {
      const path = join(dir, entry.name);
      if (entry.isDirectory()) {
        if (SKIP.has(entry.name) || (entry.name.startsWith(".") && entry.name !== ".github"))
          continue;
        walk(path, depth + 1);
      } else if (entry.isFile()) {
        if (!EXTENSIONS.has(extname(entry.name).toLowerCase())) continue;
        let size: number;
        try {
          size = statSync(path).size;
        } catch {
          continue;
        }
        if (size === 0 || size > MAX_BYTES) continue;
        const score = iconScore(relative(cwd, path), size, project);
        if (score !== undefined && (!best || score > best.score) && !fromTemplate(path))
          best = { path, score };
      }
    }
  };
  walk(cwd, 0);
  return best?.path;
}

/** Each folder's picture, looked for once in a while: the walk reads many folders. */
export class ProjectIcons {
  private readonly found = new Map<string, { path: string | undefined; at: number }>();

  constructor(
    private readonly ttlMs = 10 * 60_000,
    private readonly now: () => number = Date.now,
  ) {}

  find(cwd: string): string | undefined {
    const known = this.found.get(cwd);
    if (known && this.now() - known.at < this.ttlMs) return known.path;
    const path = findProjectIcon(cwd);
    this.found.set(cwd, { path, at: this.now() });
    return path;
  }
}
