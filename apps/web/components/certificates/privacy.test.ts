import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the certificate screens (D75, docs/Certificate_Rules.md C7). A certificate carries a child's
 * name and what they earned: it lives in TanStack memory only, with a short `gcTime`, and never reaches storage, the address
 * bar, the page title, a toast or a log. Source checks: they fail when a change adds one of those, so the change has to
 * explain itself.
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
  ["app", "[locale]", "(app)", "certificates", "[schoolId]", "[studentId]", "[badgeId]", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "classes", "[classId]", "certificates", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const SCREENS = [...files(join(WEB, "components", "certificates")), ...files(join(WEB, "lib", "certificates")), ...PAGES];
const TSX = SCREENS.filter((p) => p.endsWith(".tsx"));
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

describe("what the certificate screens never do with names and texts", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read the query string or the hash on the client", /useSearchParams|window\.history|location\.(search|hash)/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["turn text into links", /linkify|PlainText|autolink/],
    ["fetch a media link with the shared hook (pictures go through <MediaImage>)", /useMediaUrl\(/],
    ["ask for the original of a picture", /variant="ORIGINAL"|"ORIGINAL"/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("toasts only fixed sentences from the catalog, never a name or an error of its own", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\(t\(/);
    }
  });

  it("puts only ids, a school's slug and a fixed word into an address", () => {
    const source = read(join(WEB, "lib", "certificates", "paths.ts"));
    for (const match of source.matchAll(/=> `([^`]*)`/g)) {
      for (const part of match[1]!.matchAll(/\$\{([^}]*)\}/g)) {
        expect(part[1], match[1]).toMatch(/^(encodeURIComponent\((schoolId|studentId|badgeId|classId|slug)\)|badgeId \? `\?badge=\$\{encodeURIComponent\(badgeId\)\}` : "")$/);
      }
    }
    for (const path of TSX) {
      for (const call of calls(read(path), "router.replace")) expect(call, name(path)).toMatch(/^router\.replace\(classCertificatesPath\(/);
      for (const call of calls(read(path), "router.push")) expect(call, name(path)).toMatch(/^router\.push\((classCertificatesPath|certificatePath)\(/);
    }
  });

  it("keeps the language of a print in the screen's own state, never in the address", () => {
    for (const path of [join(WEB, "components", "certificates", "certificate-print.tsx"), join(WEB, "components", "certificates", "class-certificates.tsx")]) {
      const source = read(path);
      expect(source, name(path)).toMatch(/useState<string \| undefined>\(undefined\)/);
      expect(source, name(path)).not.toMatch(/router\.(push|replace)\([^)]*language/);
    }
  });

  it("gives the pages a fixed title that holds no parameter", () => {
    for (const path of PAGES) {
      const source = read(path);
      const metadata = /generateMetadata\(([^)]*)\)/.exec(source);
      expect(metadata, name(path)).not.toBeNull();
      expect(metadata?.[1]?.trim(), name(path)).toBe("");
    }
  });
});

describe("what is read is kept briefly, under one root", () => {
  it("gives every query a gcTime and every mutation gcTime 0 (or a useSubmit, which keeps no personal data)", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".ts") || p.endsWith(".tsx"))) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery", "useQueries"]) {
        for (const call of calls(source, callee)) expect(call, `${name(path)}: ${call.slice(0, 80)}`).toMatch(/gcTime/);
      }
      for (const call of calls(source, "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("keys every query of a certificate or a sheet under the cert root, by ids and a language code", () => {
    const source = read(join(WEB, "lib", "certificates", "queries.ts"));
    const keys = source.split("\n").filter((l) => /^ {2}\w+: .*as const,?$/.test(l));
    expect(keys.length).toBeGreaterThan(4);
    for (const line of keys) expect(line, line).toMatch(/\["cert"/);
    for (const path of TSX) {
      for (const call of calls(read(path), "useQuery")) {
        const key = /queryKey:\s*([^\n]*)/.exec(call)?.[1] ?? "";
        expect(key, `${name(path)}: ${key}`).not.toMatch(/studentName|displayName|\.name\b|headline|presented|closing/);
      }
    }
  });

  it("holds a certificate's person and texts only in the models built from the query data", () => {
    // Nothing of the view is copied into another store: no setQueryData and no module-level cache in the screens.
    for (const path of TSX) expect(read(path), name(path)).not.toMatch(/setQueryData|setQueriesData/);
  });
});

describe("the pictures", () => {
  it("come through <MediaImage> with the variant the sheet needs: LARGE where it is printed, SMALL or MEDIUM in previews, THUMB in lists", () => {
    const face = read(join(WEB, "components", "certificates", "certificate-face.tsx"));
    expect(face).toMatch(/mediaImage\("LARGE"\)/);
    for (const path of TSX) {
      for (const match of read(path).matchAll(/<MediaImage[^>]*?variant="(\w+)"/g)) {
        expect(["LARGE", "MEDIUM", "SMALL", "THUMB"], `${name(path)}: ${match[0]}`).toContain(match[1]);
      }
    }
  });

  it("are decoration on the sheet (alt is empty) and every <img> of the sheet's own is labelled", () => {
    for (const path of TSX) expect(read(path), name(path)).not.toMatch(/<img\b(?![^>]*\balt=)/);
  });
});
