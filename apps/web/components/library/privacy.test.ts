import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the library screens. A resource's title, description, link, licence text, takedown reason
 * and a collection's words are the school's material, and a signed file link is a bearer secret: none of it may reach
 * storage, the address bar, the page title, a toast or a log, and everything read must leave the cache soon. These are
 * source checks: they fail when a change adds one of those, so the change has to explain itself.
 */
const WEB = join(import.meta.dirname, "..", "..");

function files(dir: string, out: string[] = []): string[] {
  for (const name of readdirSync(dir)) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) files(path, out);
    else if (/\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) && !/^fixtures\./.test(name)) out.push(path);
  }
  return out;
}

const PAGES = [
  ["app", "[locale]", "(app)", "s", "[school]", "library", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "library", "resources", "[resourceId]", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "library", "collections", "[collectionId]", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const SCREENS = [...files(join(WEB, "components", "library")), ...files(join(WEB, "lib", "library")), ...PAGES];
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

describe("what the screens never do with the school's material", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the query string or the hash", /useSearchParams|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["turn text into links", /linkify|PlainText|autolink/],
    ["fetch a media link with the shared hook (signed links are asked for by a button and never kept)", /useMediaUrl\(/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("toasts only fixed sentences from the catalog, never an error (the API's words may repeat a title) or any text of its own", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\(t\(/);
    }
  });

  it("navigates only through the path builders, which hold ids and the school's slug", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const call of calls(source, "router.push")) {
        expect(call, `${name(path)}: ${call}`).toMatch(/^router\.push\((libraryPath|resourcePath|collectionPath)\(school\.slug(, [A-Za-z.]*[iI]d)?\)\)$/);
      }
      for (const match of source.matchAll(/href=\{([^}]*)\}/g)) {
        expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^(href|href\(\)|(libraryPath|resourcePath|collectionPath)\(school\.slug(, [A-Za-z.]*[iI]d)?\)|familyResourcePath\(audience, schoolId, resource\.id\)|familyLibraryBase\(audience\))$/);
      }
    }
  });

  it("keeps every path builder to ids and the school's slug", () => {
    const source = read(join(WEB, "lib", "library", "paths.ts"));
    for (const match of source.matchAll(/=> `([^`]*)`/g)) {
      for (const part of match[1]!.matchAll(/\$\{([^}]*)\}/g)) expect(part[1], match[1]).toMatch(/^(slug|base\(slug\)|encodeURIComponent\(slug\)|[A-Za-z]*Id)$/);
    }
  });
});

describe("links to other sites and signed file links", () => {
  it("opens an outside link only in a new tab with noopener and noreferrer, from a checked http(s) address", () => {
    const viewer = read(join(WEB, "components", "library", "resource-viewer.tsx"));
    expect(viewer).toContain("safeExternalHref(");
    expect(viewer).toMatch(/target="_blank" rel="noopener noreferrer"/);
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      for (const tag of read(path).matchAll(/<a\b[^>]*>/g)) expect(tag[0], name(path)).toMatch(/rel="noopener noreferrer"/);
      for (const call of calls(read(path), "window.open")) expect(call, name(path)).toMatch(/"noopener,noreferrer"/);
    }
  });

  it("keeps a signed link in the component's own state or opens it at once: never in a query, a key or storage", () => {
    for (const path of SCREENS) {
      const source = read(path);
      if (!source.includes("fetchOriginalUrl")) continue;
      expect(source, name(path)).not.toMatch(/setQueryData|useQuery|queryKey/);
    }
  });

  it("asks for audio and previews only when needed (preload none, a button under the data saver)", () => {
    const viewer = read(join(WEB, "components", "library", "resource-viewer.tsx"));
    expect(viewer).toMatch(/<audio[^>]*preload="none"/);
    expect(viewer).toContain("saver");
  });

  it("asks for MEDIUM and PDF_PREVIEW renditions only in the viewer, and THUMB in lists and the form", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      if (name(path).endsWith("resource-viewer.tsx")) continue;
      expect(source, name(path)).not.toMatch(/variant="(MEDIUM|LARGE|PDF_PREVIEW)"/);
    }
  });
});

describe("what is read is kept briefly, under one root", () => {
  it("gives every query a gcTime and every mutation gcTime 0", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".ts") || p.endsWith(".tsx"))) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery", "useQueries"]) {
        for (const call of calls(source, callee)) expect(call, `${name(path)}: ${call.slice(0, 80)}`).toMatch(/gcTime|\.\.\.base/);
      }
      for (const call of calls(source, "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("defines the shared query options with the short gcTime", () => {
    const hooks = read(join(WEB, "components", "library", "use-library.ts"));
    expect(hooks).toMatch(/const base = \{[^}]*gcTime: LIBRARY_GC_MS/);
    expect(read(join(WEB, "lib", "library", "queries.ts"))).toMatch(/LIBRARY_GC_MS = 3 \* 60_000/);
  });

  it("puts every query key under the `library` root", () => {
    const queries = read(join(WEB, "lib", "library", "queries.ts"));
    const block = queries.slice(queries.indexOf("export const lk"), queries.indexOf("};", queries.indexOf("export const lk")));
    const keys = [...block.matchAll(/=>\s*\[("[^"]*")/g)].map((m) => m[1]);
    const constants = [...block.matchAll(/^\s+all: \[("[^"]*")/gm)].map((m) => m[1]);
    expect(keys.length).toBeGreaterThan(8);
    for (const first of [...keys, ...constants]) expect(first).toBe('"library"');
  });

  it("sends an Idempotency-Key only on the two creates", () => {
    const queries = read(join(WEB, "lib", "library", "queries.ts"));
    const withKey = [...queries.matchAll(/export const (\w+) = async[^]*?(?=\nexport |\n\/\/ ---|$)/g)].filter((m) => m[0].includes("Idempotency-Key")).map((m) => m[1]);
    expect(withKey).toEqual(["createResource", "createCollection"]);
  });
});

describe("the pages", () => {
  it("take the title from a fixed label: generateMetadata has no parameters, so it cannot carry an id or a text", () => {
    for (const path of PAGES) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
  });

  it("check that every id from the address is a UUID before it goes into an API path", () => {
    for (const path of PAGES.filter((p) => /\[(resourceId|collectionId)\]/.test(p))) {
      const id = path.includes("[resourceId]") ? "resourceId" : "collectionId";
      expect(read(path), name(path)).toMatch(new RegExp(`isUuid\\(${id}\\)`));
    }
  });
});
