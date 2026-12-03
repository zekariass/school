import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the grading screens: what they handle (a child's marks, the teacher's notes to them, the period
 * grades, names) must never reach storage, the address bar, the page title, a toast or a log, and everything read must leave
 * the cache soon. These are source checks: they fail when a change adds one of those, so the change has to explain itself.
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
  ["app", "[locale]", "(app)", "grades", "page.tsx"],
  ["app", "[locale]", "(app)", "grades", "[schoolId]", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "grading", "page.tsx"],
  ["app", "[locale]", "(app)", "family", "grades", "page.tsx"],
  ["app", "[locale]", "(app)", "family", "grades", "[studentId]", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const SCREENS = [...files(join(WEB, "components", "grading")), ...files(join(WEB, "lib", "grading")), ...PAGES];
/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

/** The source of every call `name(...)`, found by balancing the brackets (not by guessing where it ends). */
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

describe("what the screens never do with children's marks", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the query string or the hash", /useSearchParams|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["turn text into links", /linkify|PlainText|autolink/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("toasts only fixed sentences from the catalog, never an error (the API's words may repeat a name) or any text of its own", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\(t\(/);
    }
  });

  it("navigates only to paths made of ids", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/router\.(push|replace)\(/);
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^\/s\/\$\{encodeURIComponent\(school\.slug\)\}\/grading$/);
    }
  });

  it("keeps every path builder to ids and the school's slug", () => {
    const source = read(join(WEB, "lib", "grading", "paths.ts"));
    for (const match of source.matchAll(/=> `([^`]*)`|\): string =>\s*`([^`]*)`/g)) {
      const template = match[1] ?? match[2] ?? "";
      for (const part of template.matchAll(/\$\{([^}]*)\}/g)) expect(part[1], template).toMatch(/^(slug|encodeURIComponent\(slug\)|[A-Za-z]*Id)$/);
    }
  });

  it("names every downloaded file with a fixed name (never a class's or a child's)", () => {
    for (const path of SCREENS) for (const call of calls(read(path), "saveBlob")) expect(call, name(path)).toMatch(/^saveBlob\(blob, "[a-z-]+\.csv"\)$/);
  });

  it("never sends an Idempotency-Key with marks, publication or period grades (only the creates carry one)", () => {
    const queries = read(join(WEB, "lib", "grading", "queries.ts"));
    const keyed = [...queries.matchAll(/export const (\w+) = async[^]*?(?=\nexport const |\n\/\/ ---|$)/g)].filter((m) => /Idempotency-Key/.test(m[0])).map((m) => m[1]);
    expect(keyed.sort()).toEqual(["copyTemplate", "createAssessment", "createPlan", "createRubric", "createScheme", "openMarklist", "requestAmendment"]);
  });
});

describe("what is read is kept briefly, under one root", () => {
  const UNSCOPED_OK = /fetchMyChildren/; // the family pages' own shared children list (ids and names the guardian already sees all over the family area)

  it("gives every query a gcTime and every mutation gcTime 0", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".ts") || p.endsWith(".tsx"))) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery", "useQueries"]) {
        for (const call of calls(source, callee)) {
          if (UNSCOPED_OK.test(call)) continue;
          expect(call, `${name(path)}: ${call.slice(0, 80)}`).toMatch(/gcTime|\.\.\.base/);
        }
      }
      for (const call of calls(source, "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("defines the shared query options with the short gcTime", () => {
    const hooks = read(join(WEB, "components", "grading", "use-grading.ts"));
    expect(hooks).toMatch(/const base = \{[^}]*gcTime: GRADING_GC_MS/);
    const queries = read(join(WEB, "lib", "grading", "queries.ts"));
    expect(queries).toMatch(/GRADING_GC_MS = 3 \* 60_000/);
  });

  it("puts every query key under the `grading` root", () => {
    const queries = read(join(WEB, "lib", "grading", "queries.ts"));
    const block = queries.slice(queries.indexOf("export const gk"), queries.indexOf("};", queries.indexOf("export const gk")));
    const keys = [...block.matchAll(/=>\s*\[("[^"]*")/g)].map((m) => m[1]);
    const constants = [...block.matchAll(/^\s+all: \[("[^"]*")/gm)].map((m) => m[1]);
    expect(keys.length).toBeGreaterThan(8);
    for (const first of [...keys, ...constants]) expect(first).toBe('"grading"');
  });

  it("keeps drafts of marks in component state only (never a query, storage or the URL)", () => {
    const grid = read(join(WEB, "components", "grading", "gradebook-grid.tsx"));
    expect(grid).toMatch(/useState<GridState>/);
    expect(grid).not.toMatch(/setQueryData|persist/);
  });
});

describe("the pages", () => {
  it("take the title from a fixed label: generateMetadata has no parameters, so it cannot carry an id or a text", () => {
    for (const path of PAGES) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
  });

  it("check that every id from the address is a UUID before it goes into an API path", () => {
    for (const path of PAGES.filter((p) => /\[(schoolId|studentId)\]/.test(p))) {
      const source = read(path);
      for (const id of ["schoolId", "studentId"].filter((i) => path.includes(`[${i}]`))) expect(source, `${name(path)} ${id}`).toMatch(new RegExp(`isUuid\\([^)]*\\b${id}\\b`));
    }
  });
});
