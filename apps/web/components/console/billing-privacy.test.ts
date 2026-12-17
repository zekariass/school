import { readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the tutor billing screens (M27c). What they show (amounts, invoice numbers, a tutor's id, a void reason) must never
 * reach storage, the address bar, the page title, a log or an HTML sink; invoices are read when asked for and dropped soon after;
 * nothing here writes a person's name. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const BILLING_PAGE = ["app", "[locale]", "(platform)", "platform", "billing", "page.tsx"];

const SCREENS = [
  ["components", "console", "billing-view.tsx"],
  ["components", "console", "billing-prices.tsx"],
  ["components", "console", "billing-settings.tsx"],
  ["components", "console", "billing-invoices.tsx"],
  ["lib", "console", "billing.ts"],
  ["lib", "console", "billing-settings.ts"],
  BILLING_PAGE,
].map((parts) => join(WEB, ...parts));

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);
const source = (...parts: string[]) => read(join(WEB, ...parts));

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

describe("what the tutor billing screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the address", /useSearchParams|router\.replace|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("never shows a toast that carries an amount, a number or an id: its sentences are fixed", () => {
    for (const path of SCREENS) {
      for (const call of calls(read(path), "toast")) expect(call, name(path)).not.toMatch(/amount|invoice|number|tutor|subscriber/i);
    }
    // The only toasts are `successMessage` of useSubmit: fixed catalog sentences, no interpolated values.
    for (const path of SCREENS) {
      for (const match of read(path).matchAll(/successMessage: ([^,\n]+)/g)) expect(match[1], name(path)).toMatch(/^t\("[a-zA-Z.]+"\)$/);
    }
  });

  it("navigates and links only to fixed paths, never with a value of an invoice, a price or a tutor", () => {
    for (const path of SCREENS) {
      const code = read(path);
      for (const call of calls(code, "router.push")) expect(call, name(path)).toBe("");
      for (const match of code.matchAll(/href=(\{`[^`]*`\}|"[^"]*"|\{[^}]*\})/g)) {
        expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^"\/platform\/audit-log\?action=(billing|setting)\."$/);
      }
    }
  });
});

describe("what is read here is not kept", () => {
  it("drops every mutation at once, or gives it an idempotent key that dies with the dialog", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      for (const call of [...calls(read(path), "useMutation"), ...calls(read(path), "useSubmit")]) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("keeps lists in memory for a minute at most, and one invoice not at all", () => {
    for (const parts of [
      ["components", "console", "billing-prices.tsx"],
      ["components", "console", "billing-invoices.tsx"],
    ]) {
      const code = source(...parts);
      for (const call of [...calls(code, "useQuery"), ...calls(code, "useInfiniteQuery")]) {
        // The reference list of countries is public data and uses a long staleTime instead.
        if (call.includes("queryKeys.countries")) continue;
        expect(call, parts.join("/")).toMatch(/gcTime: (BILLING_GC_MS|0)/);
      }
    }
    const invoices = source("components", "console", "billing-invoices.tsx");
    const detail = calls(invoices, "useQuery").find((c) => c.includes("bk.invoice("));
    expect(detail).toMatch(/gcTime: 0/);
  });

  it("keeps filters, amounts and typed values in component state, never in a query key beyond ids and codes", () => {
    const keys = source("lib", "console", "billing.ts");
    const block = keys.slice(keys.indexOf("export const bk"), keys.indexOf("const api"));
    expect(block).not.toMatch(/amount|name|phone|email|note/i);
    // The tutor filter is a UUID (checked), the country and status are codes.
    expect(keys).toMatch(/UUID\.test\(value\)/);
  });
});

describe("what is sent", () => {
  it("sends an Idempotency-Key on the one create (a price) and none on retire, void or plan updates", () => {
    const lib = source("lib", "console", "billing.ts");
    expect(calls(lib, "createPlanPrice")[0]).toBeDefined();
    const create = lib.slice(lib.indexOf("export async function createPlanPrice"), lib.indexOf("export async function retirePlanPrice"));
    expect(create).toMatch(/"Idempotency-Key": idempotencyKey/);
    expect(lib.slice(lib.indexOf("export async function retirePlanPrice"))).not.toMatch(/Idempotency-Key/);
    const prices = source("components", "console", "billing-prices.tsx");
    expect(prices).toMatch(/createPlanPrice\(planCode, body, key\)/);
  });

  it("sends amounts as whole minor units through the shared money parser, with no float arithmetic", () => {
    const lib = source("lib", "console", "billing.ts");
    expect(lib).toMatch(/parseMoney\(input\.amount, input\.currencyCode, digits\)/);
    expect(lib).not.toMatch(/parseFloat|Number\(input\.amount\)|\* 100|Math\.round/);
    const prices = source("components", "console", "billing-prices.tsx");
    expect(prices).not.toMatch(/parseFloat|Math\.round|\* 100/);
  });

  it("takes times in the display place's zone, never the browser's", () => {
    for (const parts of [
      ["components", "console", "billing-prices.tsx"],
      ["lib", "console", "billing.ts"],
    ]) {
      const code = source(...parts);
      expect(code, parts.join("/")).not.toMatch(/getTimezoneOffset|Intl\.DateTimeFormat\(\)\.resolvedOptions|toLocale(Date|Time)String/);
    }
    expect(source("components", "console", "billing-prices.tsx")).toMatch(/useDisplayPlace\(\)\?\.timeZone/);
  });

  it("names no country, currency or amount: every one comes from the API", () => {
    for (const path of SCREENS) {
      expect(read(path), name(path)).not.toMatch(/\b(ETB|USD|KES|EUR)\b|Africa\/|\+251|"ET"/);
    }
  });
});

describe("the page", () => {
  it("takes its title from a fixed label: generateMetadata has no parameters", () => {
    expect(source(...BILLING_PAGE)).toMatch(/export async function generateMetadata\(\)/);
  });
});
