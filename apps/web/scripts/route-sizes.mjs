/**
 * First-load JavaScript per route, from the output of `next build` (Next 16 with Turbopack prints no sizes).
 *
 *   npm run build -w school-web && npm run sizes -w school-web            print the table
 *   npm run sizes -w school-web -- --check                                fail when a route is over its budget
 *   npm run sizes -w school-web -- --json                                 machine-readable
 *
 * "First load" = the scripts the browser needs to start a route: the framework files of the root (`rootMainFiles`) plus every chunk of the layouts and the page on the route's own segment chain, compressed with gzip
 * (what a CDN sends when brotli is not negotiated; brotli is shown too). Chunks loaded later (dynamic imports) are
 * not counted: that is the point of lazy-loading them. Budgets live in `payload-budget.json`.
 */
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { dirname, join, relative } from "node:path";
import { fileURLToPath } from "node:url";
import { runInNewContext } from "node:vm";
import { brotliCompressSync, gzipSync } from "node:zlib";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const next = join(root, ".next");
const appDir = join(next, "server", "app");

if (!existsSync(appDir)) {
  console.error("No build output: run `npm run build -w school-web` first.");
  process.exit(2);
}

const sizeCache = new Map();
function sizeOf(file) {
  let size = sizeCache.get(file);
  if (!size) {
    const bytes = readFileSync(join(next, file));
    size = { raw: bytes.length, gzip: gzipSync(bytes).length, brotli: brotliCompressSync(bytes).length };
    sizeCache.set(file, size);
  }
  return size;
}

function* walk(dir) {
  for (const entry of readdirSync(dir)) {
    const path = join(dir, entry);
    if (statSync(path).isDirectory()) yield* walk(path);
    else if (entry === "page_client-reference-manifest.js") yield path;
  }
}

const build = JSON.parse(readFileSync(join(next, "build-manifest.json"), "utf8"));
// `polyfillFiles` are loaded with `nomodule` (old browsers only), so they are not part of a modern first load.
const shared = [...(build.rootMainFiles ?? [])];

/**
 * The path of an app entry below `apps/web/app/`, or null for a key that is not one. Turbopack prefixes keys with the project
 * root, which is the repository root when a worktree sets `turbopack.root` (`[project]/.claude/worktrees/x/apps/web/app/...`),
 * so the prefix is matched loosely: a strict match silently compared nothing.
 */
const APP_ENTRY = /^\[project\]\/(?:.*?\/)?apps\/web\/app\//;
const appEntry = (key) => (APP_ENTRY.test(key) ? key.replace(APP_ENTRY, "") : null);

/**
 * The client reference manifest of one page. Next writes it as a script that registers the manifest on
 * `globalThis.__RSC_MANIFEST` (a JSON literal up to 16.4; from 16.5 a small program that builds it from string tables), so the
 * script is run in an empty context of its own (no require, no process, no file system) and the registered manifest is read.
 */
function readManifest(path) {
  const sandbox = {};
  sandbox.globalThis = sandbox;
  try {
    runInNewContext(readFileSync(path, "utf8"), sandbox, { timeout: 1000 });
  } catch {
    return null;
  }
  const registered = Object.values(sandbox.__RSC_MANIFEST ?? {});
  return registered.length === 1 ? registered[0] : null;
}

/** Only the first (en) page of a route counts: `/en/x` and `/am/x` use the same chunks. */
const rows = [];
for (const manifestPath of walk(appDir)) {
  const manifest = readManifest(manifestPath);
  if (!manifest) continue;
  const pageKey = Object.keys(manifest.entryJSFiles ?? {}).find((k) => k.endsWith("/page"));
  if (!pageKey) continue;
  const pageEntry = appEntry(pageKey);
  if (pageEntry === null) continue;
  const segmentDir = pageEntry.replace(/\/page$/, "");
  const files = new Set(shared);
  for (const [key, chunks] of Object.entries(manifest.entryJSFiles)) {
    const entry = appEntry(key);
    if (entry === null) continue;
    const kind = entry.slice(entry.lastIndexOf("/") + 1);
    if (!["layout", "template", "page"].includes(kind)) continue;
    const entryDir = entry.slice(0, Math.max(0, entry.lastIndexOf("/")));
    if (entryDir === segmentDir || segmentDir.startsWith(`${entryDir}/`) || entryDir === "") {
      for (const chunk of chunks) files.add(chunk);
    }
  }
  let raw = 0;
  let gzip = 0;
  let brotli = 0;
  for (const file of files) {
    if (!file.endsWith(".js")) continue;
    const size = sizeOf(file);
    raw += size.raw;
    gzip += size.gzip;
    brotli += size.brotli;
  }
  const route = `/${segmentDir.replace("[locale]", ":locale").replace(/\/?\([^)]+\)/g, "").replace(/^\//, "")}`.replace(/\/$/, "") || "/";
  rows.push({ route, files: files.size, rawKB: round(raw), gzipKB: round(gzip), brotliKB: round(brotli) });
}

function round(bytes) {
  return Math.round((bytes / 1024) * 10) / 10;
}

rows.sort((a, b) => b.gzipKB - a.gzipKB);

const budgetFile = join(root, "payload-budget.json");
const budgets = existsSync(budgetFile) ? JSON.parse(readFileSync(budgetFile, "utf8")) : {};

if (process.argv.includes("--json")) {
  console.log(JSON.stringify(rows, null, 2));
  process.exit(0);
}

const width = Math.max(...rows.map((r) => r.route.length), 5);
console.log(`${"route".padEnd(width)}  chunks  raw KB  gzip KB  brotli KB  budget gzip KB`);
let failed = 0;
for (const row of rows) {
  const budget = budgets[row.route]?.gzipKB;
  const over = budget !== undefined && row.gzipKB > budget;
  if (over) failed++;
  console.log(
    `${row.route.padEnd(width)}  ${String(row.files).padStart(6)}  ${String(row.rawKB).padStart(6)}  ${String(row.gzipKB).padStart(7)}  ${String(row.brotliKB).padStart(9)}  ${budget === undefined ? "-" : budget}${over ? "  OVER BUDGET" : ""}`,
  );
}
console.log(`\nshared files: ${shared.length}, relative to ${relative(process.cwd(), root) || "."}`);
// A budget for a route that was not measured is a failure too: renamed routes and unrecognised build output must not pass silently.
const measured = new Set(rows.map((r) => r.route));
const unmeasured = Object.keys(budgets).filter((route) => !route.startsWith("_") && !measured.has(route));
if (process.argv.includes("--check") && (rows.length === 0 || unmeasured.length > 0)) {
  console.error(rows.length === 0 ? "No route was measured." : `Budgeted route(s) not measured: ${unmeasured.join(", ")}`);
  process.exit(1);
}
if (process.argv.includes("--check") && failed > 0) {
  console.error(`${failed} route(s) over budget.`);
  process.exit(1);
}
