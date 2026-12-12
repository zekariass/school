import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the tutor's payout screens (M49w). An account number is typed into one dialog's state, sent once through a
 * mutation that is reset after every outcome, and goes nowhere else: no query or key, address bar, storage, document title,
 * toast or log. Amounts, bank names and masked numbers live in TanStack memory briefly. Source checks: a change that adds one of
 * these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");

const list = (dir: string, pattern: RegExp) =>
  readdirSync(dir)
    .filter((file) => pattern.test(file) && !file.includes(".test."))
    .map((file) => join(dir, file));

const SCREENS = [...list(join(WEB, "components", "payouts"), /\.tsx?$/), ...list(join(WEB, "lib", "payouts"), /\.ts$/)];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);
const file = (...parts: string[]) => join(WEB, ...parts);

describe("what the payout screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the page's own address", /useSearchParams|window\.history|location\.(search|hash|replace|assign|href)|searchParams|useRouter|usePathname/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink or make links out of text", /dangerouslySetInnerHTML|innerHTML|linkify|PlainText/],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
    ["send an account number anywhere but the one dialog", /accountNumber(?!Masked)/],
  ])("does not %s", (what, pattern) => {
    for (const path of SCREENS) {
      if (what.startsWith("send an account number") && (path.endsWith("account-dialog.tsx") || path.endsWith(join("lib", "payouts", "rules.ts")) || path.endsWith(join("lib", "payouts", "types.ts")))) continue;
      expect(read(path), name(path)).not.toMatch(pattern);
    }
  });

  it("adds an account from one place, through a mutation that is reset after every outcome", () => {
    for (const path of SCREENS) {
      if (path.endsWith("account-dialog.tsx") || path.endsWith(join("lib", "payouts", "queries.ts"))) continue;
      expect(read(path), name(path)).not.toMatch(/addPayoutAccount/);
    }
    const dialog = read(file("components", "payouts", "account-dialog.tsx"));
    expect(dialog).toContain("useMutation(oneShotOptions(addPayoutAccount))");
    expect(dialog).toContain("sendThrough(");
    expect(dialog).toContain("reset: add.reset");
    expect(dialog).toContain('setNumber("")');
    expect(dialog).not.toMatch(/setQueryData|\buseInfiniteQuery\b|fetchQuery|prefetch|queryKey:[^}]*number/i);
    // never a password field (a password manager would offer to save it) and never autofilled
    expect(dialog).not.toContain('type="password"');
    expect(dialog.match(/autoComplete="off"/g)?.length).toBeGreaterThanOrEqual(2);
    expect(dialog).toContain("spellCheck={false}");
    const send = read(file("lib", "payouts", "send.ts"));
    expect(send).toMatch(/gcTime: 0/);
    expect(send).toMatch(/retry: false/);
    expect(send).toMatch(/finally \{\s*mutation\.reset\(\)/);
  });

  it("calls the add-account endpoint without an Idempotency-Key and the request endpoint with one", () => {
    const queries = read(file("lib", "payouts", "queries.ts"));
    const add = /export async function addPayoutAccount[\s\S]*?\n\}/.exec(queries)?.[0] ?? "";
    expect(add).toContain("payout-accounts");
    expect(add).not.toMatch(/Idempotency-Key/);
    const ask = /export async function requestPayout[\s\S]*?\n\}/.exec(queries)?.[0] ?? "";
    expect(ask).toContain("Idempotency-Key");
  });

  it("keeps every query key free of what the person typed", () => {
    const keys = read(file("lib", "payouts", "queries.ts"));
    const block = /export const pyk = \{[\s\S]*?\};/.exec(keys)?.[0] ?? "";
    expect(block).not.toMatch(/\(\s*\w+\s*\)\s*=>|=>\s*\[/);
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(/queryKey:\s*\[[^\]]*(amount|number|holder|text)/i);
  });

  it("drops every act's mutation at once and asks again for what an act can change", () => {
    for (const path of list(join(WEB, "components", "payouts"), /\.tsx$/)) {
      const source = read(path);
      for (const match of source.matchAll(/useMutation\(\{([\s\S]{0,40})/g)) expect(match[1], name(path)).toMatch(/gcTime: 0/);
    }
    const requests = read(file("components", "payouts", "requests-card.tsx"));
    expect(requests).toContain("pyk.requests");
    expect(requests).toContain("pyk.terms");
    // Withdraw is offered only from the pure rule, the API decides again
    expect(requests).toContain("canWithdraw(payout)");
    expect(requests).not.toMatch(/payout\.status\s*===/);
  });

  it("keeps the payouts in memory briefly", () => {
    expect(read(file("lib", "payouts", "queries.ts"))).toMatch(/PAYOUT_GC_MS = 3 \* 60_000/);
    for (const path of list(join(WEB, "components", "payouts"), /\.tsx$/)) {
      const source = read(path);
      const queries = source.match(/\buse(Infinite)?Query\(\{/g)?.length ?? 0;
      expect(source.match(/gcTime: PAYOUT_GC_MS/g)?.length ?? 0, name(path)).toBe(queries);
    }
  });
});
