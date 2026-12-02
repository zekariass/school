import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the curriculum screens. The platform editor handles reference data, but a student's mastery
 * level, the teacher's basis note and the evidence behind a level are children's data, and a reader of somebody else's
 * progress is audited by the API. None of it may reach storage, the address bar, the page title, a toast or a log; what is
 * read leaves the cache soon; and the screens ask for it only when the person asks. These are source checks: they fail when a
 * change adds one of those, so the change has to explain itself.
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
  ["app", "[locale]", "(platform)", "platform", "curriculum", "page.tsx"],
  ["app", "[locale]", "(platform)", "platform", "curriculum", "versions", "[versionId]", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "curriculum", "page.tsx"],
  ["app", "[locale]", "(app)", "family", "progress", "page.tsx"],
  ["app", "[locale]", "(app)", "family", "progress", "[studentId]", "page.tsx"],
  ["app", "[locale]", "(app)", "progress", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const SCREENS = [...files(join(WEB, "components", "curriculum")), ...files(join(WEB, "lib", "curriculum")), ...PAGES];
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

describe("what the curriculum screens never do", () => {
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

  it("toasts only fixed sentences from the catalog, never an error or text of its own", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\((t\(|options\.successMessage)/);
    }
  });

  it("navigates only through ids: no router.push of anything but a version path built from an id", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const call of calls(source, "router.push")) expect(call, `${name(path)}: ${call}`).toMatch(/^router\.push\((`\/platform\/curriculum\/versions\/\$\{id\}`|"\/platform\/curriculum")\)$/);
    }
  });

  it("keeps every path builder to ids and the school's slug", () => {
    const source = read(join(WEB, "lib", "curriculum", "paths.ts"));
    for (const match of source.matchAll(/=> `([^`]*)`/g)) {
      for (const part of match[1]!.matchAll(/\$\{([^}]*)\}/g)) expect(part[1], match[1]).toMatch(/^(encodeURIComponent\(slug\)|[A-Za-z]*Id)$/);
    }
  });

  it("has no way to read a note, a level or a score into a URL, a key or a title", () => {
    const queries = read(join(WEB, "lib", "curriculum", "queries.ts"));
    const block = queries.slice(queries.indexOf("export const ck"), queries.indexOf("};", queries.indexOf("export const ck")));
    // keys hold ids, filters and the typed search text of the picker: never a note or a level
    expect(block).not.toMatch(/note|level:|basis|score/i);
  });
});

describe("what is read is kept briefly, under one root", () => {
  it("gives every query a gcTime and every mutation gcTime 0", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".ts") || p.endsWith(".tsx"))) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery", "useQueries"]) {
        for (const call of calls(source, callee)) expect(call, `${name(path)}: ${call.slice(0, 80)}`).toMatch(/gcTime|\.\.\.(base|progress)|\.\.\.(base)/);
      }
      for (const call of calls(source, "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("defines the shared query options with the short gcTime", () => {
    expect(read(join(WEB, "components", "curriculum", "use-curriculum.ts"))).toMatch(/const base = \{ gcTime: CURRICULUM_GC_MS/);
    expect(read(join(WEB, "lib", "curriculum", "queries.ts"))).toMatch(/CURRICULUM_GC_MS = 3 \* 60_000/);
  });

  it("never refetches somebody else's progress by itself (every read is audited and rate limited)", () => {
    const hooks = read(join(WEB, "components", "curriculum", "use-curriculum.ts"));
    expect(hooks).toMatch(/const progress = \{[^}]*refetchOnWindowFocus: false[^}]*refetchOnReconnect: false/);
    const mastery = hooks.slice(hooks.indexOf("export function useMastery"));
    expect(mastery).toContain("...progress");
    expect(read(join(WEB, "components", "curriculum", "student-progress.tsx"))).not.toMatch(/refetchInterval/);
  });

  it("puts every query key under the `curriculum` root", () => {
    const queries = read(join(WEB, "lib", "curriculum", "queries.ts"));
    const block = queries.slice(queries.indexOf("export const ck"), queries.indexOf("};", queries.indexOf("export const ck")));
    const keys = [...block.matchAll(/(?:=>\s*|:\s*)\[("[^"]*")/g)].map((m) => m[1]);
    expect(keys.length).toBeGreaterThan(20);
    for (const first of keys) expect(first).toBe('"curriculum"');
  });

  it("sends an Idempotency-Key only on creates and on a mastery decision, never on an update, a delete or the import", () => {
    const queries = read(join(WEB, "lib", "curriculum", "queries.ts"));
    const withKey = [...queries.matchAll(/export const (\w+) = async[^]*?(?=\nexport |\n\/\/ ---|$)/g)].filter((m) => m[0].includes("withKey(")).map((m) => m[1]);
    expect(withKey).toEqual(["createSystem", "createVersion", "cloneVersion", "createLevel", "createSubject", "createTopic", "createObjective", "adoptVersion", "recordMastery"]);
  });

  it("keeps the CSV text out of any query or state: it is read for one call and dropped", () => {
    const panel = read(join(WEB, "components", "curriculum", "import-panel.tsx"));
    expect(panel).not.toMatch(/useState<string>|setText|setCsv|setQueryData/);
    expect(panel).toContain("chosen.file.text()");
    // what the screen keeps is the File handle, a digest and the report
    expect(panel).toMatch(/interface Chosen \{[^}]*file: File;[^}]*digest: string \| null;/);
  });
});

describe("the pages", () => {
  it("take the title from a fixed label: generateMetadata has no parameters, so it cannot carry an id or a text", () => {
    for (const path of PAGES) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
  });

  it("check that every id from the address is a UUID before it goes into an API path", () => {
    for (const path of PAGES.filter((p) => /\[(versionId|studentId)\]/.test(p))) {
      const id = path.includes("[versionId]") ? "versionId" : "studentId";
      expect(read(path), name(path)).toMatch(new RegExp(`isUuid\\(${id}\\)`));
    }
  });
});
