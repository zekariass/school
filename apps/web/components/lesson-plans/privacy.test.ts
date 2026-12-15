import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the lesson-plan screens. A plan's title and sections and a reviewer's comment are staff-only
 * text: none of it may reach storage, the address, the page title, a toast or a log, and everything read must leave the
 * cache soon. These are source checks: they fail when a change adds one of those, so the change has to explain itself.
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

const PAGES = [
  ["app", "[locale]", "(app)", "s", "[school]", "lesson-plans", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "lesson-plans", "[planId]", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "lesson-plans", "setup", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const SCREENS = [...files(join(WEB, "components", "lesson-plans")), ...files(join(WEB, "lib", "lesson-plans")), ...PAGES];
/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

/** The source of every call `name(...)`, found by balancing the brackets. */
function calls(source: string, callee: string): string[] {
  const out: string[] = [];
  let from = 0;
  for (;;) {
    const start = source.indexOf(`${callee}(`, from);
    if (start < 0) return out;
    let depth = 0;
    let end = start + callee.length;
    for (; end < source.length; end++) {
      if (source[end] === "(") depth++;
      else if (source[end] === ")" && --depth === 0) break;
    }
    out.push(source.slice(start, end + 1));
    from = end;
  }
}

describe("what the screens never do with plan text", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the query string or the hash", /useSearchParams|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["turn text into links", /linkify|PlainText|autolink/],
    ["cut typed text off", /maxLength=/],
  ])("does not %s", (_what, pattern) => {
    // The headings and names of a school's formats (`template-dialog.tsx`) are not plan text and the API refuses more than 200
    // characters of them, so that one dialog may limit them while typing.
    for (const path of SCREENS) {
      if (pattern.source === "maxLength=" && path.endsWith("template-dialog.tsx")) continue;
      expect(read(path), name(path)).not.toMatch(pattern);
    }
  });

  it("toasts only fixed sentences from the catalog", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\((t\("[a-zA-Z]+"\)|message)\)$/);
    }
    // `message` is only ever one of those fixed sentences.
    const detail = read(join(WEB, "components", "lesson-plans", "plan-detail.tsx"));
    for (const call of calls(detail, "done")) if (call.startsWith("done(p")) expect(call).toMatch(/^done\(p, t\("[a-zA-Z]+"\)\)$/);
  });

  it("builds paths from the school's slug and ids only, and takes static page titles", () => {
    const paths = read(join(WEB, "lib", "lesson-plans", "paths.ts"));
    for (const match of paths.matchAll(/=> `([^`]*)`/g)) {
      for (const part of match[1]!.matchAll(/\$\{([^}]*)\}/g)) expect(part[1], match[1]).toMatch(/^(base\(slug\)|encodeURIComponent\(slug\)|planId)$/);
    }
    for (const path of PAGES) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
    expect(read(PAGES[1]!)).toMatch(/isUuid\(planId\)/);
    expect(paths).toContain("lessonPlanSetupPath = (slug: string): string => `${base(slug)}/setup`");
  });
});

describe("what is read is kept briefly, under one root", () => {
  it("gives every query the short gcTime and every mutation gcTime 0", () => {
    for (const path of SCREENS) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery"]) {
        for (const call of calls(source, callee)) expect(call, `${name(path)}: ${call.slice(0, 80)}`).toMatch(/\.\.\.base/);
      }
      for (const call of calls(source, "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
    expect(read(join(WEB, "components", "lesson-plans", "use-lesson-plans.ts"))).toMatch(/const base = \{[^}]*gcTime: LESSON_PLANS_GC_MS/);
    expect(read(join(WEB, "lib", "lesson-plans", "queries.ts"))).toMatch(/LESSON_PLANS_GC_MS = 3 \* 60_000/);
  });

  it("puts every query key under the `lesson-plans` root", () => {
    const queries = read(join(WEB, "lib", "lesson-plans", "queries.ts"));
    const block = queries.slice(queries.indexOf("export const lpk"), queries.indexOf("};", queries.indexOf("export const lpk")));
    const keys = [...block.matchAll(/(?:=>|all:)\s*\[("[^"]*")/g)].map((m) => m[1]);
    expect(keys.length).toBeGreaterThan(8);
    for (const first of keys) expect(first).toBe('"lesson-plans"');
    for (const path of SCREENS) {
      for (const match of read(path).matchAll(/queryKey: \[([^\]]*)\]/g)) expect(match[1], name(path)).toMatch(/^\.\.\.lpk\.all/);
    }
  });

  it("sends an Idempotency-Key only on the creates the API marks idempotent (plans, formats, reviewer appointments)", () => {
    const queries = read(join(WEB, "lib", "lesson-plans", "queries.ts"));
    const withKey = [...queries.matchAll(/export const (\w+) = async[^]*?(?=\nexport |$)/g)].filter((m) => m[0].includes("Idempotency-Key")).map((m) => m[1]);
    expect(withKey).toEqual(["createPlan", "planWeek", "createTemplate", "appointReviewer"]);
  });
});
