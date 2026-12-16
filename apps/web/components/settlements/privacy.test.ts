import { readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the school payout screens (D46). A school's balances, payouts and above all its bank account number must never reach
 * storage, a URL beyond an id, the page title, a toast that carries a value, or a log. The full number is read only through a mutation that
 * is dropped at once (`gcTime: 0`, never a query or a key); the account form sends the number through a mutation that keeps nothing and
 * never with an `Idempotency-Key`. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const FILES = [
  "components/settlements/school-payouts.tsx",
  "components/console/school-payouts-view.tsx",
  "lib/settlements/queries.ts",
  "lib/settlements/core.ts",
  "app/[locale]/(app)/s/[school]/fees/payouts/page.tsx",
  "app/[locale]/(app)/s/[school]/fees/payouts/[payoutId]/page.tsx",
  "app/[locale]/(platform)/platform/school-payouts/page.tsx",
].map((path) => join(WEB, path));

const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");

describe("the school payout screens keep money and account numbers in memory", () => {
  it.each(FILES.map((path) => [relative(WEB, path), path]))("%s uses no storage, log or document title", (_name, path) => {
    const code = read(path);
    expect(code).not.toMatch(/localStorage|sessionStorage|indexedDB|document\.cookie/);
    expect(code).not.toMatch(/console\.(log|info|warn|error|debug)/);
    expect(code).not.toMatch(/document\.title/);
    expect(code).not.toMatch(/searchParams|useSearchParams|router\.push\(/);
  });

  it("reads a full number only through a dropped mutation, never a query", () => {
    const view = read(FILES[1]!);
    expect(view).toMatch(/useMutation\(\{ gcTime: 0, mutationFn: \(\) => fetchAccountNumber\(/);
    expect(view).not.toMatch(/useQuery\([^)]*fetchAccountNumber/);
    expect(read(FILES[2]!)).toMatch(/fetchAccountNumber[\s\S]*cache: "no-store"/);
  });

  it("registers an account through a mutation that keeps nothing and sends no Idempotency-Key", () => {
    const school = read(FILES[0]!);
    expect(school).toMatch(/useMutation\(\{\s*gcTime: 0,\s*mutationFn: \(\) =>\s*registerAccount\(/);
    expect(school).not.toMatch(/useSubmit/);
    const lib = read(FILES[2]!);
    const register = lib.slice(lib.indexOf("export const registerAccount"), lib.indexOf("async function downloadCsv"));
    expect(register).not.toContain("Idempotency-Key");
  });

  it("puts no value into a toast: every toast is a fixed sentence or the API's problem", () => {
    for (const path of FILES) {
      for (const call of read(path).match(/toast\.(success|error)\([^;]*\)/g) ?? []) {
        expect(call).toMatch(/toast\.(success|error)\((done|errorMessage\(error, t\("actFailed"\)\))\)/);
      }
    }
  });
});
