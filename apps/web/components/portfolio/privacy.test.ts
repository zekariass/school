import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the portfolio screens: what they handle (a child's own work, titles, reflections, collection
 * names, a teacher's notes, comments and feedback) must never reach storage, the address bar, the page title, a toast or a
 * log, and everything read must leave the cache soon. These are source checks: they fail when a change adds one of those,
 * so the change has to explain itself.
 */
const WEB = join(import.meta.dirname, "..", "..");

function files(dir: string, out: string[] = []): string[] {
  for (const name of readdirSync(dir)) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) files(path, out);
    else if (/\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name)) out.push(path);
  }
  return out;
}

const PAGE_DIRS = [
  ["app", "[locale]", "(app)", "portfolio"],
  ["app", "[locale]", "(app)", "family", "portfolio"],
  ["app", "[locale]", "(app)", "s", "[school]", "portfolio"],
].map((parts) => join(WEB, ...parts));

const PAGES = PAGE_DIRS.flatMap((dir) => files(dir));
const SCREENS = [...files(join(WEB, "components", "portfolio")), ...files(join(WEB, "lib", "portfolio")), ...PAGES];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

describe("what the portfolio screens never do with a child's work", () => {
  it("covers the screens and the six routes", () => {
    expect(SCREENS.length).toBeGreaterThan(25);
    expect(PAGES.filter((p) => p.endsWith("page.tsx")).length).toBeGreaterThanOrEqual(8);
  });

  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the query string or the hash", /useSearchParams|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["turn text into links", /linkify|PlainText|autolink/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("toasts only fixed sentences from the catalog", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      // `t("…")`, or a choice between such sentences (the item form's `capturing ? t("captured") : …`).
      for (const match of source.matchAll(/toast\.success\(([^;]*)/g)) expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^(t[a-zA-Z]*\(|capturing \? t\()/);
    }
  });

  it("keeps the static section name as the title of every route", () => {
    for (const path of PAGES.filter((p) => p.endsWith("page.tsx"))) {
      const source = read(path);
      expect(source, name(path)).toMatch(/export async function generateMetadata\(\)/);
      expect(source, name(path)).toMatch(/title: t\("(portfolio|title)"\)/);
    }
  });

  it("gives every query a short life", () => {
    for (const path of SCREENS) {
      const source = read(path);
      const queries = (source.match(/\buse(Infinite)?Query\(\{/g) ?? []).length;
      if (queries === 0) continue;
      // Subjects and the guardian's list of children are shared with the rest of the app and hold no portfolio text.
      const shared = (source.match(/queryKey: (sk\.subjects|sk\.classRoster|familyKeys\.children)/g) ?? []).length;
      const short = (source.match(/gcTime: PORTFOLIO_GC_MS/g) ?? []).length;
      expect(short, name(path)).toBeGreaterThanOrEqual(queries - shared);
    }
  });
});
