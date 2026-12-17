import { readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the SMS delivery screens. What they show (names of environment variables, counts per provider, a masked number in
 * the answer to a test message) must never reach storage, the address bar, the page title, a log or an HTML sink; nothing here
 * handles a one-time code, a message text or a full phone number; every mutation is dropped at once; a credential is only ever the
 * NAME of an environment variable. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const PAGE = ["app", "[locale]", "(platform)", "platform", "sms", "page.tsx"];

const SCREENS = [
  ["components", "console", "sms-view.tsx"],
  ["components", "console", "sms-config.tsx"],
  ["components", "console", "sms-delivery.tsx"],
  ["lib", "console", "sms.ts"],
  PAGE,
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

describe("what the SMS screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the address", /useSearchParams|router\.replace|router\.push|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("never handles a one-time code, a message text or a phone number field", () => {
    for (const path of SCREENS) {
      expect(read(path), name(path)).not.toMatch(/otpCode|loginCode|messageText|\bphone\b|phoneNumber|type="tel"|inputMode="tel"/i);
    }
  });

  it("names no country, provider or currency: every one comes from the API", () => {
    for (const path of SCREENS) {
      expect(read(path), name(path)).not.toMatch(/\b(ETB|USD|KES|EUR)\b|Africa\/|\+251|"ET"|africastalking\.com/);
    }
  });

  it("shows toasts with fixed catalog sentences only", () => {
    for (const path of SCREENS) {
      for (const call of calls(read(path), "toast")) expect(call, name(path)).toBe("");
      for (const match of read(path).matchAll(/successMessage: ([^,\n]+)/g)) expect(match[1], name(path)).toMatch(/^t\("[a-zA-Z.]+"\)$/);
    }
  });

  it("links only to a fixed path", () => {
    for (const path of SCREENS) {
      for (const match of read(path).matchAll(/href=(\{`[^`]*`\}|"[^"]*"|\{[^}]*\})/g)) expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^"\/platform\/[a-z-]+"$/);
    }
  });
});

describe("what is read and typed here is not kept", () => {
  it("drops every mutation at once", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      for (const call of [...calls(read(path), "useMutation"), ...calls(read(path), "useSubmit")]) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("keeps every query in memory for a minute at most", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      for (const call of calls(read(path), "useQuery")) expect(call, name(path)).toMatch(/gcTime: SMS_GC_MS/);
    }
  });

  it("keys queries by nothing but a window of hours", () => {
    const lib = source("lib", "console", "sms.ts");
    const block = lib.slice(lib.indexOf("export const smk"), lib.indexOf("const api"));
    expect(block).not.toMatch(/phone|name|secret|config|token|code/i);
  });
});

describe("what is sent", () => {
  it("sends no Idempotency-Key anywhere: nothing here is a create that must not repeat", () => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(/Idempotency-Key|idempotencyKey/);
  });

  it("holds a credential only as the name of an environment variable", () => {
    const lib = source("lib", "console", "sms.ts");
    expect(lib).toMatch(/SCHOOL_SMS_SECRET_\[A-Z0-9_\]/);
    // the templates carry names, never a key-looking value
    expect(lib).not.toMatch(/Bearer [A-Za-z0-9]{12,}/);
    expect(lib).not.toMatch(/apiKey"?\s*:\s*"[A-Za-z0-9]{8,}"/);
  });
});

describe("the page", () => {
  it("takes its title from a fixed label: generateMetadata has no parameters", () => {
    expect(source(...PAGE)).toMatch(/export async function generateMetadata\(\)/);
  });
});
