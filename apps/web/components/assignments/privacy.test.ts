import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the assignment screens: what they handle (titles and instructions of a child's class, what a
 * child wrote or photographed, the teacher's feedback, names) must never reach storage, the address bar, the page title, a toast
 * or a log, and everything read must leave the cache soon. These are source checks: they fail when a change adds one of
 * those, so the change has to explain itself.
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
  ["app", "[locale]", "(app)", "assignments", "page.tsx"],
  ["app", "[locale]", "(app)", "assignments", "[schoolId]", "[assignmentId]", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "assignments", "[assignmentId]", "page.tsx"],
  ["app", "[locale]", "(app)", "family", "assignments", "page.tsx"],
  ["app", "[locale]", "(app)", "family", "assignments", "[studentId]", "page.tsx"],
  ["app", "[locale]", "(app)", "family", "assignments", "[studentId]", "[schoolId]", "[assignmentId]", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const SCREENS = [...files(join(WEB, "components", "assignments")), ...files(join(WEB, "lib", "assignments")), ...PAGES];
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

describe("what the screens never do with children's work", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the query string or the hash", /useSearchParams|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["send an Idempotency-Key with a submission", /submissions[^]*Idempotency-Key/],
    ["turn text into links", /linkify|PlainText|autolink/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS.filter((p) => !p.endsWith("queries.ts"))) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("toasts only fixed sentences from the catalog, never an error (the API's words may repeat a title) or any text of its own", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\(t\(/);
    }
  });

  it("navigates only to paths made of ids and the school's slug", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const call of calls(source, "router.push")) {
        expect(call, `${name(path)}: ${call}`).toMatch(/^router\.push\(`\/s\/\$\{encodeURIComponent\(school\.slug\)\}\/classes\/\$\{[A-Za-z.]*[cC]lassId\}\?tab=assignments`\)$/);
      }
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) {
        expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^\/s\/\$\{encodeURIComponent\(school\.slug\)\}\/classes\/\$\{[A-Za-z.]*[cC]lassId\}\?tab=(assignments|grades)$/);
      }
    }
  });

  it("keeps every path builder to ids", () => {
    const source = read(join(WEB, "lib", "assignments", "paths.ts"));
    for (const match of source.matchAll(/=> `([^`]*)`|\): string =>\s*`([^`]*)`/g)) {
      const template = match[1] ?? match[2] ?? "";
      for (const part of template.matchAll(/\$\{([^}]*)\}/g)) expect(part[1], template).toMatch(/^(slug|encodeURIComponent\(slug\)|[A-Za-z]*Id)$/);
    }
  });
});

describe("what is read is kept briefly, under one root", () => {
  const UNSCOPED_OK = /fetchMyChildren/; // the family pages' own, shared children list (ids, names the guardian already sees all over the family area)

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
    const hooks = read(join(WEB, "components", "assignments", "use-assignments.ts"));
    expect(hooks).toMatch(/const base = \{[^}]*gcTime: ASSIGNMENTS_GC_MS/);
    const queries = read(join(WEB, "lib", "assignments", "queries.ts"));
    expect(queries).toMatch(/ASSIGNMENTS_GC_MS = 3 \* 60_000/);
  });

  it("puts every query key under the `assignments` root", () => {
    const queries = read(join(WEB, "lib", "assignments", "queries.ts"));
    const block = queries.slice(queries.indexOf("export const ak"), queries.indexOf("};", queries.indexOf("export const ak")));
    const keys = [...block.matchAll(/=>\s*\[("[^"]*")/g)].map((m) => m[1]);
    const constants = [...block.matchAll(/^\s+all: \[("[^"]*")/gm)].map((m) => m[1]);
    expect(keys.length).toBeGreaterThan(5);
    for (const first of [...keys, ...constants]) expect(first).toBe('"assignments"');
  });

  it("starts an attempt with the clientOpId and no Idempotency-Key header", () => {
    const queries = read(join(WEB, "lib", "assignments", "queries.ts"));
    const start = queries.slice(queries.indexOf("export const startSubmission"), queries.indexOf("export const editSubmission"));
    expect(start).not.toMatch(/headers/);
    expect(start).not.toMatch(/Idempotency/);
  });
});

describe("the pages", () => {
  it("take the title from a fixed label: generateMetadata has no parameters, so it cannot carry an id or a text", () => {
    for (const path of PAGES) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
  });

  it("check that every id from the address is a UUID before it goes into an API path", () => {
    for (const path of PAGES.filter((p) => /\[(assignmentId|schoolId|studentId)\]/.test(p))) {
      const source = read(path);
      for (const id of ["assignmentId", "schoolId", "studentId"].filter((i) => path.includes(`[${i}]`))) expect(source, `${name(path)} ${id}`).toMatch(new RegExp(`isUuid\\([^)]*\\b${id}\\b`));
    }
  });
});
