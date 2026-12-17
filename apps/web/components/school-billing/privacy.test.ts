import { readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the school billing screens (M31): the workspace's plan page and the console's school prices and discounts. Amounts,
 * invoice numbers, student counts, discount notes and ids never reach storage, the address bar, the page title, a log or an HTML
 * sink; every mutation is dropped from memory at once; nothing writes a country, a currency or an amount literal.
 */
const WEB = join(import.meta.dirname, "..", "..");
const SCREENS = [
  ["components", "school-billing", "school-billing-view.tsx"],
  ["components", "school-billing", "pay-plan-invoice-dialog.tsx"],
  ["components", "school-billing", "use-school-billing.ts"],
  ["components", "console", "billing-school-prices.tsx"],
  ["components", "console", "billing-school-discounts.tsx"],
  ["lib", "school-billing", "billing.ts"],
  ["lib", "console", "school-billing.ts"],
  ["app", "[locale]", "(app)", "s", "[school]", "billing", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");

describe("what the school billing screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the address", /useSearchParams|router\.replace|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["name a currency or a country", /["'](ETB|USD|KES|ET|KE)["']/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), relative(WEB, path)).not.toMatch(pattern);
  });

  it("keeps every mutation out of memory once it settles", () => {
    for (const path of SCREENS) {
      const code = read(path);
      for (const match of code.matchAll(/useSubmit\(\{[\s\S]*?\n {2}\}\)/g)) expect(match[0], relative(WEB, path)).toMatch(/gcTime: 0/);
    }
  });

  it("titles the page with fixed words only", () => {
    const page = read(SCREENS.at(-1)!);
    expect(page).toMatch(/generateMetadata\(\)/);
    expect(page).not.toMatch(/params/);
  });
});
