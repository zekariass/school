import { readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the data-governance screens (M21a, web): the person's "Your data" card, a school's page and the platform's
 * section. What they handle (who asked for an export or an erasure, whom a hold is on, a hold's note, the archive of an
 * export) must never reach storage, the address bar, the page title, a toast or a log, and must not stay in the cache once
 * nobody looks at it. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const PAGES = [
  ["app", "[locale]", "(app)", "s", "[school]", "data-governance", "page.tsx"],
  ["app", "[locale]", "(platform)", "platform", "data-governance", "page.tsx"],
  ["app", "[locale]", "(app)", "account", "page.tsx"],
];
const COMPONENTS = [
  ["components", "account", "your-data-card.tsx"],
  ["components", "school", "data-governance-view.tsx"],
  ["components", "console", "data-governance-view.tsx"],
  ["components", "governance", "parts.tsx"],
  ["components", "governance", "policy-dialog.tsx"],
];
const LIB = [
  ["lib", "governance", "queries.ts"],
  ["lib", "governance", "view.ts"],
  ["lib", "governance", "reauth.ts"],
];
const abs = (parts: string[]) => join(WEB, ...parts);

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

/** The source of every call `callee(...)`, found by balancing the brackets. */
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

const SCREENS = [...COMPONENTS, ...LIB].map(abs);

describe("what the data-governance screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["change the page title", /document\.title/],
    ["show a toast of their own", /\btoast\b/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("puts nothing they show into the address", () => {
    for (const path of [...COMPONENTS, ["lib", "governance", "queries.ts"]].map(abs)) {
      expect(read(path), name(path)).not.toMatch(/useSearchParams|router\.(replace|push)|window\.history|location\.(search|hash)|searchParams/);
    }
  });

  it("goes to the sign-in page only to sign in again, back to the account page", () => {
    const source = read(abs(["lib", "governance", "view.ts"]));
    expect(source).toMatch(/return `\/\$\{locale\}\/sign-in\?next=\$\{encodeURIComponent\(`\/\$\{locale\}\/account`\)\}`/);
    const reauth = read(abs(["lib", "governance", "reauth.ts"]));
    expect(reauth).toMatch(/window\.location\.assign\(reauthHref\(locale\)\)/);
  });

  it("toasts only a fixed, generic sentence on success (useSubmit's successMessage is a plain catalog key)", () => {
    for (const path of COMPONENTS.map(abs)) {
      for (const match of read(path).matchAll(/successMessage:\s*([^,\n]+)/g)) {
        expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^t\("[A-Za-z]+"\)$/);
      }
    }
  });
});

describe("what is read here is not kept", () => {
  it("drops every mutation at once: notes, reasons, ids and the filed request leave the cache when it settles", () => {
    for (const path of COMPONENTS.map(abs).filter((p) => p.endsWith(".tsx"))) {
      for (const call of calls(read(path), "useSubmit")) expect(call, name(path)).toMatch(/gcTime: 0/);
      for (const call of calls(read(path), "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("reads every list of people, holds or requests with gcTime 0 and everything else for a minute at most", () => {
    for (const path of COMPONENTS.map(abs).filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const call of [...calls(source, "useQuery"), ...calls(source, "useInfiniteQuery")]) {
        expect(call, name(path)).toMatch(/gcTime: (0|GOVERNANCE_GC_MS)/);
        // What names a person (requests, holds, one request) is never kept after the screen is left.
        if (/gk\.(mine|schoolHolds|schoolRequests|platformHolds|platformRequests?)\b/.test(call)) expect(call, name(path)).toMatch(/gcTime: 0/);
      }
    }
  });

  it("keeps the query keys to ids and filters: no note, reason, name, phone or e-mail address", () => {
    const source = read(abs(["lib", "governance", "queries.ts"]));
    const keys = source.slice(source.indexOf("export const gk"), source.indexOf("const api"));
    expect(keys).not.toMatch(/note|reason|name|phone|email|text|query|search/i);
  });

  it("saves the archive of an export from a button press and never keeps it", () => {
    const queries = read(abs(["lib", "governance", "queries.ts"]));
    const download = queries.slice(queries.indexOf("export async function downloadExport"), queries.indexOf("// --- a school's side"));
    expect(download).toMatch(/cache: "no-store"/);
    expect(download).toMatch(/URL\.revokeObjectURL/);
    expect(download).not.toMatch(/setQueryData|localStorage|sessionStorage|caches\./);
    const card = read(abs(["components", "account", "your-data-card.tsx"]));
    // The download is a plain function called by a click, never the function of a query.
    expect(card).not.toMatch(/queryFn:[^\n]*downloadExport/);
    expect(card).toMatch(/onClick=\{\(\) => void download\(\)\}/);
  });
});

describe("what is sent", () => {
  const queries = read(abs(["lib", "governance", "queries.ts"]));
  const body = (fn: string) => queries.slice(queries.indexOf(`export async function ${fn}`), queries.indexOf("\n}\n", queries.indexOf(`export async function ${fn}`)) + 3);

  it("sends an Idempotency-Key on the three creates (a request, two holds) and on nothing else", () => {
    for (const fn of ["createRequest", "placeSchoolHold", "placePlatformHold"]) expect(body(fn), fn).toMatch(/"Idempotency-Key": idempotencyKey/);
    for (const fn of ["cancelRequest", "releaseSchoolHold", "decideSchoolRequest", "setPolicy", "removePolicy", "releasePlatformHold", "decidePlatformRequest"]) {
      expect(body(fn), fn).not.toMatch(/Idempotency-Key/);
    }
  });

  it("files for oneself without a subject and for a child with the child's id in the body", () => {
    expect(body("createRequest")).toMatch(/body: \{ type, \.\.\.\(subjectUserId \? \{ subjectUserId \} : \{\}\) \}/);
    expect(queries).not.toMatch(/me\/data-requests\?|subjectUserId=/);
  });
});

describe("the pages", () => {
  it("take the title from a fixed label: generateMetadata has no parameters", () => {
    for (const parts of PAGES) expect(read(abs(parts)), parts.join("/")).toMatch(/export async function generateMetadata\(\)/);
  });
});
