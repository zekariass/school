import { readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the reconciliation screens (M29). Payments' amounts and references (ours, the provider's, the refund's or chargeback's that
 * finance types) must never reach storage, a URL beyond an id, the page title, a query key, a toast that carries a value, or a log. A
 * reference typed to find a payment goes once in a POST body from a dropped mutation (`gcTime: 0`) and is kept only in component state.
 * Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const FILES = [
  "components/console/reconciliation-view.tsx",
  "lib/reconciliation/queries.ts",
  "lib/reconciliation/core.ts",
  "app/[locale]/(platform)/platform/reconciliation/page.tsx",
].map((path) => join(WEB, path));

const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");

describe("the reconciliation screens keep amounts and references in memory", () => {
  it.each(FILES.map((path) => [relative(WEB, path), path]))("%s uses no storage, log, document title or URL parameter", (_name, path) => {
    const code = read(path);
    expect(code).not.toMatch(/localStorage|sessionStorage|indexedDB|document\.cookie/);
    expect(code).not.toMatch(/console\.(log|info|warn|error|debug)/);
    expect(code).not.toMatch(/document\.title/);
    expect(code).not.toMatch(/searchParams|useSearchParams|router\.push\(/);
  });

  it("looks a payment up only through a dropped mutation, with the reference in the body", () => {
    const view = read(FILES[0]!);
    expect(view).toMatch(/useMutation\(\{ gcTime: 0, mutationFn: \(value: string\) => lookupPayment\(value\) \}\)/);
    expect(view).not.toMatch(/useQuery\([^)]*lookupPayment/);
    const lib = read(FILES[1]!);
    expect(lib).toMatch(/lookupPayment[\s\S]*POST\("\/api\/v1\/platform\/payments\/lookup", \{ body: \{ reference \}, cache: "no-store" \}/);
  });

  it("builds query keys from ids and codes only", () => {
    const lib = read(FILES[1]!);
    const keys = lib.slice(lib.indexOf("export const rc = {"), lib.indexOf("};", lib.indexOf("export const rc = {")));
    expect(keys).not.toMatch(/reference|amount/i);
  });

  it("sends the reversal and the run request with an Idempotency-Key, and decides discrepancies through mutations that keep nothing", () => {
    const view = read(FILES[0]!);
    expect(view).toMatch(/useSubmit<\{ reasonCode: ReversalReason[\s\S]*reversePayment\(payment\.id, body, key\)/);
    expect(view).toMatch(/useSubmit<void, Run>\(\{\s*mutationFn: \(_, key\) => requestRun\(key\)/);
    expect(view).toMatch(/useMutation\(\{\s*gcTime: 0,\s*mutationFn: fn,/);
  });

  it("puts no value into a toast: every toast is a fixed sentence or the API's problem", () => {
    for (const path of FILES) {
      for (const call of read(path).match(/toast\.(success|error)\([^;]*\)/g) ?? []) {
        expect(call).toMatch(/toast\.(success|error)\((done|errorMessage\(error, t\("actFailed"\)\))\)/);
      }
    }
  });
});
