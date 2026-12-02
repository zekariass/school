import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the student-number and ID-card screens (M35 web). A card's QR token is a bearer secret shown
 * once; names, photos, student numbers and card numbers are children's data. None of it may reach storage, the address bar,
 * the page title, a toast or a log, and everything read must leave the cache soon. These are source checks: they fail when a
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
  ["app", "[locale]", "(app)", "s", "[school]", "id-cards", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "id-cards", "print", "page.tsx"],
  ["app", "[locale]", "(app)", "s", "[school]", "settings", "student-numbers", "page.tsx"],
  ["app", "[locale]", "(app)", "id-card", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const SCREENS = [...files(join(WEB, "components", "idcards")), ...files(join(WEB, "lib", "idcards")), join(WEB, "lib", "family", "schools.ts"), ...PAGES];
const TSX = SCREENS.filter((p) => p.endsWith(".tsx"));
/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);
const base = (path: string) => path.split("/").pop()!;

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

describe("what the screens never do with names, numbers, photos and tokens", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the query string or the hash", /useSearchParams|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["turn text into links", /linkify|PlainText|autolink/],
    ["fetch a media link with the shared hook (pictures go through <MediaImage>)", /useMediaUrl\(/],
    ["ask for a large rendition (the card photo is SMALL, lists are THUMB)", /variant="(MEDIUM|LARGE|ORIGINAL)"/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("toasts only fixed sentences from the catalog, never an error or any text of its own", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\(t\(/);
    }
  });

  it("navigates only through the path builders, which hold ids and the school's slug", () => {
    for (const path of TSX) {
      const source = read(path);
      for (const call of calls(source, "router.push")) {
        expect(call, `${name(path)}: ${call}`).toMatch(/^router\.push\((idCardsPrintPath|idCardsPath)\(school\.slug\)\)$/);
      }
      for (const match of source.matchAll(/href=\{([^}]*)\}/g)) {
        expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^(sheet\.backPath|idCardsPath\(school\.slug\)|studentPagePath\(slug, card\.studentId\)|settingsPath\(school\.slug\))$/);
      }
    }
  });

  it("keeps every path builder to ids and the school's slug", () => {
    const source = read(join(WEB, "lib", "idcards", "cards.ts"));
    for (const match of source.matchAll(/=> `([^`]*)`/g)) {
      for (const part of match[1]!.matchAll(/\$\{([^}]*)\}/g)) expect(part[1], match[1]).toMatch(/^(slug|encodeURIComponent\(slug\)|ID_CARDS_PRINT_SEGMENT|studentId)$/);
    }
  });
});

describe("the QR token of a card", () => {
  const WITH_TOKEN = new Set(["cards.ts", "card-dialogs.tsx", "id-card-face.tsx", "id-card-panel.tsx", "id-card-print.tsx", "batch-panel.tsx", "queries.ts", "issued-id-cards-context.tsx"]);

  it("appears only in the files that issue, hold or print it", () => {
    for (const path of SCREENS) {
      if (/qrPayload|QrCode/.test(read(path))) expect(WITH_TOKEN.has(base(path)), name(path)).toBe(true);
    }
  });

  it("is never shown to a student or a guardian: their screens do not draw a QR or know the token", () => {
    const family = read(join(WEB, "components", "idcards", "family-cards.tsx"));
    expect(family).not.toMatch(/qrPayload|QrCode|qr-code/);
    for (const call of calls(read(join(WEB, "lib", "idcards", "queries.ts")), "fetchMyCards")) expect(call).not.toMatch(/qr/i);
  });

  it("is asked for only by calls that keep nothing: a mutation with gcTime 0, never a query, a key or a cache write", () => {
    for (const path of TSX) {
      const source = read(path);
      for (const callee of ["issueCard", "reissueCard", "issueBatch"]) {
        if (!calls(source, callee).length) continue;
        expect(source, `${name(path)}: ${callee}`).toMatch(/useMutation\(\{\s*gcTime: 0/);
        expect(source, name(path)).not.toMatch(/setQueryData|setQueriesData|queryKey:[^\n]*qr/);
      }
    }
  });

  it("is sent without an Idempotency-Key and never cached by the browser", () => {
    const source = read(join(WEB, "lib", "idcards", "queries.ts"));
    // Only the creates of a format and of a template carry the key (the API allows it there).
    const keyed = [...source.matchAll(/export (?:const|async function) (\w+)[^]*?(?=\nexport |\n\/\/ ---|$)/g)].filter((m) => m[0].includes("Idempotency-Key")).map((m) => m[1]);
    expect(keyed.sort()).toEqual(["createFormat", "createTemplate"]);
    for (const fn of ["issueCard", "reissueCard", "issueBatch"]) {
      const body = source.slice(source.indexOf(`${fn}`), source.indexOf(`${fn}`) + 1200);
      expect(body, fn).toContain('cache: "no-store"');
    }
  });

  it("is dropped by the print page's provider when the page is left, on pagehide and by a reload", () => {
    const source = read(join(WEB, "components", "idcards", "issued-id-cards-context.tsx"));
    expect(source).toContain("isIdCardsPrintPath(pathname)");
    expect(source).toContain('"pagehide"');
    expect(source).not.toMatch(/localStorage|sessionStorage|queryClient|setQueryData/);
  });
});

describe("what is read is kept briefly, under one root", () => {
  it("gives every query a gcTime and every mutation gcTime 0", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".ts") || p.endsWith(".tsx"))) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery", "useQueries"]) {
        for (const call of calls(source, callee)) expect(call, `${name(path)}: ${call.slice(0, 80)}`).toMatch(/gcTime/);
      }
      for (const call of calls(source, "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("keys every query under the idcards root (or the school's shared lists)", () => {
    const source = read(join(WEB, "lib", "idcards", "queries.ts"));
    for (const match of source.matchAll(/\]\s+as const/g)) expect(match).toBeTruthy();
    for (const line of source.split("\n").filter((l) => /^ {2}\w+: .*as const,?$/.test(l))) expect(line, line).toMatch(/\["idcards"/);
  });

  it("puts no student number, name, card number or photo id into a query key", () => {
    for (const path of TSX) {
      for (const call of [...calls(read(path), "useQuery"), ...calls(read(path), "useInfiniteQuery")]) {
        const key = /queryKey:\s*([^\n]*)/.exec(call)?.[1] ?? "";
        expect(key, `${name(path)}: ${key}`).not.toMatch(/studentNumber|cardNo|displayName|photoMediaId|\.name\b|qrPayload/);
      }
    }
  });
});
