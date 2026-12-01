import { readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the platform-administration screens (user search and locks, the support view and its oversight list,
 * system health, audit counts). What they handle (a searched phone number or e-mail address, an account's memberships,
 * devices and deliveries, lock notes, support reasons) must never reach storage, the address bar, the page title, a toast
 * or a log, and must not stay in the cache once nobody looks at it. Source checks: a change that adds one of these has
 * to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const PLATFORM_PAGES = ["app", "[locale]", "(platform)", "platform"];

const SCREENS = [
  ["components", "console", "users-view.tsx"],
  ["components", "console", "support-session-view.tsx"],
  ["components", "console", "support-sessions-view.tsx"],
  ["components", "console", "health-view.tsx"],
  ["components", "console", "problem-notice.tsx"],
  ["lib", "console", "platform-admin.ts"],
  ["lib", "console", "user-search.ts"],
  ["lib", "console", "support.ts"],
  ["lib", "console", "health.ts"],
  [...PLATFORM_PAGES, "users", "page.tsx"],
  [...PLATFORM_PAGES, "support", "page.tsx"],
  [...PLATFORM_PAGES, "support", "[sessionId]", "page.tsx"],
  [...PLATFORM_PAGES, "health", "page.tsx"],
].map((parts) => join(WEB, ...parts));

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

describe("what the platform administration screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["write what they show into the address", /useSearchParams|router\.replace|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("navigates only to ids: the support view's id and the support list", () => {
    for (const path of SCREENS) {
      for (const call of calls(read(path), "router.push")) {
        expect(call, name(path)).toMatch(/^router\.push\((`\/platform\/support\/\$\{session\.id\}`|"\/platform\/support")\)$/);
      }
      for (const match of read(path).matchAll(/href=\{`([^`]*)`\}/g)) {
        expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^\/platform\/support\/\$\{session\.id\}$/);
      }
    }
  });

  it("keeps what was searched for out of every query key: keys hold ids and filters only", () => {
    const source = read(join(WEB, "lib", "console", "platform-admin.ts"));
    const keys = source.slice(source.indexOf("export const pak"), source.indexOf("const api"));
    expect(keys).not.toMatch(/phone|email|query|search|value/i);
    // The search is a mutation whose input is the typed value: it is never a query.
    const users = read(join(WEB, "components", "console", "users-view.tsx"));
    expect(users).not.toMatch(/queryKey: \[[^\]]*(phone|email|value)/);
    expect(users).not.toMatch(/useQuery\(\{[^}]*searchUser/);
  });

  it("sends a searched phone number or e-mail address only in a request body, never in a URL", () => {
    const admin = read(join(WEB, "lib", "console", "platform-admin.ts"));
    expect(admin).toMatch(/POST\("\/api\/v1\/platform\/users\/search", \{ body: query \}\)/);
    expect(admin).not.toMatch(/GET\("\/api\/v1\/platform\/users\/search"/);
    const admins = read(join(WEB, "components", "console", "school-admins.tsx"));
    expect(admins).toMatch(/POST\("\/api\/v1\/platform\/users\/lookup", \{ body: \{ phone: normalized \} \}\)/);
    expect(admins).not.toMatch(/users\/lookup", \{ params/);
  });
});

describe("what is read here is not kept", () => {
  const read1 = (parts: string[]) => read(join(WEB, ...parts));

  it("drops every mutation at once (the search result, locks, the opening and closing of a support view)", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      for (const call of calls(read(path), "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("keeps the support view's account at gcTime 0 and removes it when the window ends or is closed", () => {
    const source = read1(["components", "console", "support-session-view.tsx"]);
    const queries = calls(source, "useQuery");
    expect(queries).toHaveLength(1);
    expect(queries[0]).toMatch(/gcTime: 0/);
    expect(queries[0]).toMatch(/staleTime: Infinity/);
    expect(queries[0]).toMatch(/refetchOnWindowFocus: false/);
    expect(source.match(/removeQueries\(\{ queryKey: pak\.account\(sessionId\) \}\)/g)?.length).toBeGreaterThanOrEqual(2);
  });

  it("gives every other query of these screens a short gcTime", () => {
    for (const parts of [
      ["components", "console", "users-view.tsx"],
      ["components", "console", "support-sessions-view.tsx"],
      ["components", "console", "health-view.tsx"],
    ]) {
      const source = read1(parts);
      for (const call of [...calls(source, "useQuery"), ...calls(source, "useInfiniteQuery")]) {
        expect(call, parts.join("/")).toMatch(/gcTime: PLATFORM_GC_MS/);
      }
    }
  });

  it("sends no Idempotency-Key on lock and unlock, and one on opening a support view", () => {
    const source = read1(["components", "console", "users-view.tsx"]);
    const lock = source.slice(source.indexOf("export function LockDialog"), source.indexOf("function LockHistory"));
    expect(lock).not.toMatch(/Idempotency-Key|useSubmit/);
    const open = source.slice(source.indexOf("export function SupportOpenDialog"));
    expect(open).toMatch(/"Idempotency-Key": idempotencyKey/);
    expect(open).toMatch(/useSubmit/);
  });
});

describe("the pages", () => {
  const pages = SCREENS.filter((p) => p.endsWith("page.tsx"));

  it("take the title from a fixed label: generateMetadata has no parameters", () => {
    for (const path of pages) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
  });

  it("check that the session id of the address is a UUID before it is used", () => {
    const path = pages.find((p) => p.includes("[sessionId]"));
    expect(path).toBeDefined();
    expect(read(path!)).toMatch(/isUuid\(sessionId\)/);
  });
});
