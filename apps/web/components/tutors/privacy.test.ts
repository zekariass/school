import { readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the tutor screens (M25): a tutor's identity documents, qualifications, profile text and a reviewer's
 * reads of them. None of it may reach storage, the address bar, the page title, a toast or a log; review reads are not
 * kept (`gcTime` 0); a document is never drawn into a page, prefetched or cached, only opened on a button press through
 * the API's one-time signed link. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const PLATFORM_PAGES = ["app", "[locale]", "(platform)", "platform", "tutors"];

const TUTOR_SIDE = [
  ["components", "tutors", "create-profile.tsx"],
  ["components", "tutors", "listing-tab.tsx"],
  ["components", "tutors", "profile-tab.tsx"],
  ["components", "tutors", "qualifications-tab.tsx"],
  ["components", "tutors", "shared.tsx"],
  ["components", "tutors", "tutor-entry-card.tsx"],
  ["components", "tutors", "tutor-hub.tsx"],
  ["components", "tutors", "verification-tab.tsx"],
  // M26: the tutor's directory settings and preview.
  ["components", "tutors", "availability-card.tsx"],
  ["components", "tutors", "curriculum-card.tsx"],
  ["components", "tutors", "places-card.tsx"],
  ["components", "tutors", "preview-card.tsx"],
  ["components", "tutors", "settings-card.tsx"],
  ["components", "tutors", "teaching-tab.tsx"],
  ["app", "[locale]", "(app)", "tutor", "page.tsx"],
  // M27c: the listing subscription, its invoices and receipts, and the payment of an invoice (more in subscription-privacy.test.ts).
  ["components", "tutors", "subscription-card.tsx"],
  ["components", "tutors", "pay-invoice-dialog.tsx"],
  ["components", "tutors", "invoices-view.tsx"],
  ["components", "tutors", "invoice-detail.tsx"],
  ["components", "tutors", "invoice-parts.tsx"],
  ["components", "tutors", "terms-gate.tsx"],
  ["components", "tutors", "tutor-shell.tsx"],
  ["app", "[locale]", "(app)", "tutor", "invoices", "page.tsx"],
  ["app", "[locale]", "(app)", "tutor", "invoices", "[invoiceId]", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const REVIEW_SIDE = [
  ["components", "console", "tutor-dialogs.tsx"],
  ["components", "console", "tutor-parts.tsx"],
  ["components", "console", "tutor-request-view.tsx"],
  ["components", "console", "tutors-view.tsx"],
  [...PLATFORM_PAGES, "page.tsx"],
  [...PLATFORM_PAGES, "[requestId]", "page.tsx"],
].map((parts) => join(WEB, ...parts));

const LIB = [
  ["lib", "tutors", "queries.ts"],
  ["lib", "tutors", "view.ts"],
  ["lib", "tutors", "types.ts"],
  ["lib", "tutors", "teaching.ts"],
  ["lib", "tutors", "subscription.ts"],
].map((parts) => join(WEB, ...parts));

const SCREENS = [...TUTOR_SIDE, ...REVIEW_SIDE, ...LIB];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

/** The source of every call `callee(...)`, found by balancing the brackets. */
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

describe("what the tutor screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["write what they show into the address", /useSearchParams|router\.replace|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("navigates only to ids: the request id, the list and the tutor area", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/router\.push|redirect\(/);
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) {
        expect(match[1], `${name(path)}: ${match[0]}`).toMatch(/^\/platform\/tutors\/\$\{item\.requestId\}$/);
      }
    }
  });

  it("keeps names, text and documents out of every query key: keys hold ids and a status filter only", () => {
    const source = read(join(WEB, "lib", "tutors", "queries.ts"));
    const keys = source.slice(source.indexOf("export const tk"), source.indexOf("const api"));
    expect(keys).not.toMatch(/name|headline|bio|phone|email|title|note|media|document/i);
  });

  it("puts no title, name, status or text in a page title: generateMetadata has no parameters", () => {
    for (const path of [...TUTOR_SIDE, ...REVIEW_SIDE].filter((p) => p.endsWith("page.tsx"))) {
      expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
    }
  });

  it("checks that the request id of the address is a UUID before it is used", () => {
    const path = REVIEW_SIDE.find((p) => p.includes("[requestId]"));
    expect(path).toBeDefined();
    expect(read(path!)).toMatch(/isUuid\(requestId\)/);
  });
});

describe("what is read here is not kept", () => {
  const read1 = (parts: string[]) => read(join(WEB, ...parts));

  it("drops every mutation at once", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      for (const call of calls(read(path), "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("reads a request once per opening: gcTime 0, never stale, no refetch on focus or reconnect", () => {
    const source = read1(["components", "console", "tutor-request-view.tsx"]);
    const queries = calls(source, "useQuery");
    expect(queries).toHaveLength(1);
    expect(queries[0]).toMatch(/gcTime: 0/);
    expect(queries[0]).toMatch(/staleTime: Infinity/);
    expect(queries[0]).toMatch(/refetchOnWindowFocus: false/);
    expect(queries[0]).toMatch(/refetchOnReconnect: false/);
  });

  it("gives the reviewer's lists a short gcTime and the tutor's own data a few minutes", () => {
    const lists = read1(["components", "console", "tutors-view.tsx"]);
    for (const call of calls(lists, "useInfiniteQuery")) expect(call).toMatch(/gcTime: REVIEW_LIST_GC_MS/);
    for (const path of TUTOR_SIDE.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const call of [...calls(source, "useQuery"), ...calls(source, "useInfiniteQuery")]) expect(call, name(path)).toMatch(/gcTime: (TUTOR|DIRECTORY|SUBSCRIPTION|GROUPS|REVIEWS)_GC_MS|staleTime/);
    }
  });

  it("never draws a document: no image, frame or media hook in the screens that handle identity documents", () => {
    for (const parts of [
      ["components", "tutors", "verification-tab.tsx"],
      ["components", "tutors", "qualifications-tab.tsx"],
      ["components", "console", "tutor-request-view.tsx"],
      ["components", "console", "tutor-parts.tsx"],
    ]) {
      const source = read1(parts);
      expect(source, parts.join("/")).not.toMatch(/<img|<iframe|<embed|<object|MediaImage|useMediaUrl|fetchMediaUrl|fetchOriginalUrl/);
    }
  });

  it("opens a document only on a press, through the one function that asks for a fresh link", () => {
    const parts = read1(["components", "console", "tutor-parts.tsx"]);
    expect(parts).not.toMatch(/useEffect|useQuery|prefetch/);
    expect(parts.match(/openDocument\(/g)).toHaveLength(1);
    const opener = parts.slice(parts.indexOf("async function open()"), parts.indexOf("return (", parts.indexOf("async function open()")));
    expect(opener).toMatch(/await openDocument\(/);
    for (const path of SCREENS.filter((p) => !p.endsWith("queries.ts") && !p.endsWith("tutor-parts.tsx"))) {
      expect(read(path), name(path)).not.toMatch(/openDocument\(|window\.open/);
    }
    const queries = read1(["lib", "tutors", "queries.ts"]);
    expect(queries.match(/window\.open\(/g)).toHaveLength(1);
    expect(queries).toMatch(/window\.open\(signed\.url, "_blank", "noopener,noreferrer"\)/);
    expect(queries).toMatch(/cache: "no-store"/);
    // An image is never opened through its original: only a PDF is.
    expect(queries).toMatch(/kind === "pdf" \? "ORIGINAL" : "MEDIUM"/);
  });

  it("sends an Idempotency-Key only on the two creates, and never on a review decision", () => {
    const queries = read1(["lib", "tutors", "queries.ts"]);
    const withKey = queries.match(/export async function (\w+)[^{]*\{[^}]*Idempotency-Key/g)?.map((m) => /function (\w+)/.exec(m)?.[1]);
    expect(withKey).toEqual(["createProfile", "addQualification"]);
  });

  it("keeps a reviewer's note out of everything the tutor sees", () => {
    for (const path of TUTOR_SIDE) expect(read(path), name(path)).not.toMatch(/reviewerNotes|\bnote\b/);
    for (const path of LIB.filter((p) => p.endsWith("view.ts") || p.endsWith("queries.ts"))) {
      // The tutor's own reads never name the internal note: only the reviewer's decision body does.
      expect(read(path), name(path)).not.toMatch(/reviewerNotes/);
    }
  });
});
