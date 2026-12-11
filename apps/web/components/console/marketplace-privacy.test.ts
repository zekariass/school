import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the marketplace console (M49w). What these screens handle (tutors' payout accounts and the full number of one, transfer
 * references, amounts, notes of operations, ids of families and learners) must never reach storage, the address bar beyond an id, the
 * page title, a toast that carries a value, or a log. The full number of an account is a secret: it is read only through a mutation
 * that is dropped at once (`gcTime: 0`), never a query or a query key. No screen here renders an address or a family's requirements
 * (the API sends none to the console). Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const PAGES = join(WEB, "app", "[locale]", "(platform)", "platform", "marketplace");

function pageFiles(dir: string, out: string[] = []): string[] {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) pageFiles(path, out);
    else if (entry.name.endsWith(".tsx")) out.push(path);
  }
  return out;
}

const COMPONENTS = readdirSync(join(WEB, "components", "console"))
  .filter((name) => name.startsWith("marketplace-") && name.endsWith(".tsx") && !name.includes(".test."))
  .map((name) => join(WEB, "components", "console", name));
const LIBS = readdirSync(join(WEB, "lib", "console"))
  .filter((name) => name.startsWith("marketplace") && name.endsWith(".ts") && !name.includes(".test."))
  .map((name) => join(WEB, "lib", "console", name));
const PAGE_FILES = pageFiles(PAGES);
const SCREENS = [...COMPONENTS, ...LIBS, ...PAGE_FILES];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

/** The source of every call `callee(...)`, found by balancing the brackets. */
function calls(code: string, callee: string): string[] {
  const out: string[] = [];
  let from = 0;
  for (;;) {
    const start = code.indexOf(`${callee}(`, from);
    if (start < 0) return out;
    let depth = 0;
    let end = start + callee.length;
    for (; end < code.length; end++) {
      if (code[end] === "(") depth++;
      else if (code[end] === ")" && --depth === 0) break;
    }
    out.push(code.slice(start, end + 1));
    from = end;
  }
}

describe("the files this canary reads", () => {
  it("covers every marketplace screen, library and page", () => {
    expect(COMPONENTS.map(name).sort()).toEqual(
      [
        "components/console/marketplace-classes.tsx",
        "components/console/marketplace-overview.tsx",
        "components/console/marketplace-parts.tsx",
        "components/console/marketplace-payouts.tsx",
        "components/console/marketplace-reports.tsx",
        "components/console/marketplace-settings.tsx",
        "components/console/marketplace-subscriptions.tsx",
      ].sort(),
    );
    expect(LIBS.length).toBeGreaterThanOrEqual(5);
    expect(PAGE_FILES.length).toBe(7);
  });
});

describe("what the marketplace screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the address", /useSearchParams|router\.(push|replace)|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("never shows a toast of its own; the only toasts are the fixed sentences of the settings' save and reset", () => {
    for (const path of SCREENS) {
      expect(read(path), name(path)).not.toMatch(/\btoast\b/);
      for (const match of read(path).matchAll(/successMessage: ([^,\n]+)/g)) expect(match[1], name(path)).toMatch(/^tb\("[a-zA-Z.]+"\)$/);
    }
  });

  it("names no country, currency or amount: every one comes from the API", () => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(/\b(ETB|USD|KES|EUR)\b|Africa\/|\+251|"ET"/);
  });

  it("renders no address and no family's requirements (the console is sent neither)", () => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(/\.(address|addressLine|street|requirements|latitude|longitude)\b|requirements:/i);
  });

  it("links only to fixed paths or to a path that ends with an id", () => {
    for (const path of SCREENS) {
      for (const match of read(path).matchAll(/href=(\{`[^`]*`\}|"[^"]*"|\{[^}]*\})/g)) {
        const href = match[1]!;
        if (href.startsWith('"')) expect(href, `${name(path)}: ${match[0]}`).toMatch(/^"\/platform\/[a-z/-]*(\?action=setting\.)?"$/);
        else expect(href, `${name(path)}: ${match[0]}`).toMatch(/^\{`\/platform\/marketplace\/subscriptions\/\$\{run\.tutorId\}`\}$|^\{(tab|page)\.href\}$|^\{href\}$/);
      }
    }
  });

  it("gives every page a fixed title: generateMetadata takes no parameters", () => {
    for (const path of PAGE_FILES) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\) \{[\s\S]*?getTranslations\("console\.nav"\)[\s\S]*?t\("marketplace"\)/);
  });
});

describe("the full number of a payout account", () => {
  it("is read only by one library call, without a cache, and never through a query", () => {
    const lib = read(join(WEB, "lib", "console", "marketplace.ts"));
    const fn = lib.slice(lib.indexOf("export async function fetchPayoutAccountNumber"), lib.indexOf("export const verifyPayoutAccount"));
    expect(fn).toMatch(/payout-accounts\/\{accountId\}\/number/);
    expect(fn).toMatch(/cache: "no-store"/);
    for (const path of SCREENS) {
      const code = read(path);
      for (const call of [...calls(code, "useQuery"), ...calls(code, "useInfiniteQuery"), ...calls(code, "useSuspenseQuery"), ...calls(code, "prefetchQuery"), ...calls(code, "fetchQuery")]) {
        expect(call, name(path)).not.toMatch(/fetchPayoutAccountNumber|\/number/);
      }
    }
  });

  it("is asked for only through a mutation with gcTime 0, and kept in component state", () => {
    const users = SCREENS.filter((path) => read(path).includes("fetchPayoutAccountNumber(") && !path.endsWith("marketplace.ts"));
    expect(users.map(name)).toEqual(["components/console/marketplace-payouts.tsx"]);
    const code = read(users[0]!);
    const mutations = calls(code, "useMutation").filter((call) => call.includes("fetchPayoutAccountNumber"));
    expect(mutations).toHaveLength(1);
    expect(mutations[0]).toMatch(/gcTime: 0/);
    // The answer goes into state and the mutation is reset at once, so its data does not stay in the mutation.
    expect(code).toMatch(/setShown\(\{ holderName: data\.holderName, accountNumber: data\.accountNumber \}\);\s*reveal\.reset\(\);/);
  });

  it("never appears in a query key", () => {
    const lib = read(join(WEB, "lib", "console", "marketplace.ts"));
    const keys = lib.slice(lib.indexOf("export const mk"), lib.indexOf("const api"));
    expect(keys).not.toMatch(/number|accountNumber|note|holder|reference|name/i);
  });
});

describe("what is kept", () => {
  it("drops every mutation at once", () => {
    for (const path of COMPONENTS) {
      for (const call of [...calls(read(path), "useMutation"), ...calls(read(path), "useSubmit")]) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("keeps lists and reads in memory for a minute at most after the screen is left", () => {
    for (const path of COMPONENTS) {
      for (const call of [...calls(read(path), "useQuery"), ...calls(read(path), "useInfiniteQuery")]) {
        // The reference list of countries and the setting definitions are public data and use a long staleTime instead.
        if (call.includes("queryKeys.countries") || call.includes("queryKeys.definitions")) continue;
        expect(call, name(path)).toMatch(/gcTime: (MARKETPLACE_GC_MS|60_000|0)/);
      }
    }
  });

  it("sends no Idempotency-Key: none of these acts is a create", () => {
    for (const path of [...COMPONENTS, ...LIBS]) expect(read(path), name(path)).not.toMatch(/Idempotency-Key/);
    // The settings' useSubmit (as on the billing page) ignores the key it is handed: the settings PUT and DELETE carry none.
    for (const path of COMPONENTS.filter((p) => !p.endsWith("marketplace-settings.tsx"))) expect(read(path), name(path)).not.toMatch(/useSubmit/);
  });
});
