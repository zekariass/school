import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";

/**
 * Children's financial data (names with amounts, balances, discounts) stays in TanStack memory with a short `gcTime`: never
 * in storage, the address, the document title, a log or a toast. This reads the sources of the fee screens and its logic.
 */
const here = fileURLToPath(new URL(".", import.meta.url));
const roots = [here, join(here, "..", "..", "lib", "fees"), join(here, "..", "..", "lib", "payments")];

/** The one file that may remember something across checkout: two ids of the payment in this tab (its own test checks that). */
const REMEMBERS = "lib/payments/return-memory.ts";

function sources(): { file: string; text: string }[] {
  return roots.flatMap((dir) =>
    readdirSync(dir)
      .filter((name) => /\.(ts|tsx)$/.test(name) && !name.includes(".test."))
      .map((name) => ({ file: `${dir.split("/").slice(-2).join("/")}/${name}`, text: readFileSync(join(dir, name), "utf8") })),
  );
}

const FORBIDDEN: [string, RegExp][] = [
  ["write to browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
  ["log", /console\.(log|info|warn|error|debug)/],
  ["write the document title", /document\.title/],
  ["write the address", /router\.replace|window\.history|location\.(search|hash)/],
  ["persist the query cache", /persistQueryClient|createSyncStoragePersister/],
];

describe("what the fee screens keep to themselves", () => {
  it("reads a meaningful number of files", () => {
    expect(sources().length).toBeGreaterThan(20);
  });

  it.each(FORBIDDEN)("never does this: %s", (_, pattern) => {
    expect(sources().filter(({ file, text }) => pattern.test(text) && !(file === REMEMBERS && pattern.source.includes("sessionStorage"))).map(({ file }) => file)).toEqual([]);
  });

  it("remembers in this tab only, never on the device", () => {
    const memory = sources().find(({ file }) => file === REMEMBERS);
    expect(memory?.text).toMatch(/sessionStorage\.setItem/);
    expect(memory?.text).not.toMatch(/localStorage|indexedDB|document\.cookie/);
  });

  it("keeps every query of the fee data on a short gc time", () => {
    // Every `useQuery`/`useInfiniteQuery` in these screens either passes `gcTime: FEES_GC_MS` or is a school-structure lookup.
    const lacking = sources()
      .filter(({ file }) => file.endsWith(".tsx") || file.endsWith("lookups.ts") || file.endsWith("use-family-has-fees.ts"))
      .flatMap(({ file, text }) => {
        const calls = text.split(/\buse(?:Infinite)?Query\(\{/).slice(1);
        return calls.filter((call) => /fk\./.test(call.slice(0, 200)) && !/gcTime/.test(call.slice(0, 500))).map(() => file);
      });
    expect(lacking).toEqual([]);
  });
});
