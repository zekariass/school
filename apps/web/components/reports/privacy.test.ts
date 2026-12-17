import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the Downloads screens (U-34). A job row holds a type code, dates, a status and counts; the file is opened through a
 * short signed link that is used at once. Nothing of a report goes into storage, an address, a title or a log, and the link is never
 * a query key or kept. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");

const list = (dir: string, pattern: RegExp) =>
  readdirSync(dir)
    .filter((file) => pattern.test(file) && !file.includes(".test."))
    .map((file) => join(dir, file));

const SCREENS = [...list(join(WEB, "components", "reports"), /\.tsx?$/), ...list(join(WEB, "lib", "reports"), /\.ts$/)];

const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");

describe("what the Downloads screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the page's own address", /useSearchParams|window\.history|location\.(search|hash|replace|href)|searchParams|useRouter|usePathname/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
  ])("does not %s", (what, pattern) => {
    for (const path of SCREENS) {
      expect(read(path), `${what}: ${relative(WEB, path)}`).not.toMatch(pattern);
    }
  });

  it("keeps the signed link out of every query key and cache", () => {
    const queries = read(join(WEB, "lib", "reports", "queries.ts"));
    expect(queries).not.toMatch(/queryKey.*(url|link)/i);
    const panel = read(join(WEB, "components", "reports", "downloads-panel.tsx"));
    // the link is fetched inside a mutation that is not kept
    expect(panel).toMatch(/useMutation\(\{\s*gcTime: 0,\s*mutationFn: async \(\) => \{\s*const url = await fetchFileLink/);
  });

  it("never fetches the file itself: only the API's link is followed", () => {
    for (const path of SCREENS) {
      expect(read(path), relative(WEB, path)).not.toMatch(/\bfetch\(|XMLHttpRequest|URL\.createObjectURL/);
    }
  });
});
