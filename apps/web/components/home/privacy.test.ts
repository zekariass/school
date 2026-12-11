import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over home tutorials (M48w). The family's address is the most sensitive field of the marketplace: it is read only when
 * the person presses "Show the address", never as a query, and it stays in one component's state and nowhere else (no storage,
 * address bar, document title, toast or log). The family's words, a child's first name and the tutor's view of a learner live in
 * TanStack memory for a short while only. No price or payment appears on a home screen. Source checks: a change that adds one of
 * these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const APP = join(WEB, "app", "[locale]", "(app)");

const list = (dir: string, pattern: RegExp) =>
  readdirSync(dir)
    .filter((file) => pattern.test(file) && !file.includes(".test."))
    .map((file) => join(dir, file));

const PAGES = [
  join(APP, "tutoring", "home-requests", "page.tsx"),
  join(APP, "tutoring", "home-requests", "[requestId]", "page.tsx"),
  join(APP, "tutor", "home-requests", "page.tsx"),
  join(APP, "tutor", "home-requests", "[requestId]", "page.tsx"),
];
const SCREENS = [...list(join(WEB, "components", "home"), /\.tsx?$/), ...list(join(WEB, "lib", "home"), /\.ts$/)];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);
const file = (...parts: string[]) => join(WEB, ...parts);

describe("what the home screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the page's own address beyond a push of a fixed path", /useSearchParams|window\.history|location\.(search|hash|replace|assign|href)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink or make links out of text", /dangerouslySetInnerHTML|innerHTML|linkify|PlainText/],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
    ["show or send a price, a currency or a payment", /priceMinor|currencyCode|amountMinor|formatMoney|useAmount|useMoney|payableType|startPayment|\/payments/],
    ["offer a way around the platform", /mailto:|tel:/],
  ])("does not %s", (what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("never reads an address as a query", () => {
    for (const path of SCREENS) {
      const source = read(path);
      // The two readers are called from one place: the options of the mutation (`gcTime: 0`), in the reveal component.
      for (const match of source.matchAll(/(read(Family|Tutor)Address)\b/g)) {
        expect(path.endsWith("address-reveal.tsx") || path.endsWith(join("lib", "home", "queries.ts")), `${name(path)} uses ${match[1]}`).toBe(true);
      }
    }
    const reveal = read(file("components", "home", "address-reveal.tsx"));
    expect(reveal).toContain("useMutation(addressReadOptions(");
    expect(reveal).not.toMatch(/useQuery|useInfiniteQuery|queryKey|setQueryData|prefetch|fetchQuery/);
    expect(reveal).toMatch(/read\.reset\(\)/);
    // It goes when the page is put away, not only when it is left, and never reaches paper.
    expect(reveal).toContain('document.addEventListener("visibilitychange"');
    expect(reveal).toContain("print:hidden");
    expect(read(file("lib", "home", "address.ts"))).toMatch(/gcTime: 0/);
  });

  it("sends the address only from the one form, and never as a query key or into an address bar", () => {
    for (const path of SCREENS) {
      const source = read(path);
      if (path.endsWith("address-form.tsx") || path.endsWith(join("lib", "home", "queries.ts"))) continue;
      expect(source, name(path)).not.toMatch(/putAddress/);
    }
    const form = read(file("components", "home", "address-form.tsx"));
    expect(form).toContain("setText(\"\")");
    expect(form).toContain("useMutation(addressSaveOptions(");
    expect(form).toContain("saveAddressThrough(");
    expect(form).toContain('autoComplete="off"');
    expect(form).not.toMatch(/setQueryData|\buseQuery\b|fetchQuery/);
    // The only key it touches is the request's own (an id), to read it again.
    expect(form.match(/queryKey: [^}]*/g)).toEqual(["queryKey: hk.familyOne(requestId) "]);
  });

  it("keeps mutations out of the cache and only the lists in it for a short while", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const match of source.matchAll(/useMutation\(\{([\s\S]*?)\}\)/g)) expect(match[1], name(path)).toMatch(/gcTime: 0/);
      for (const match of source.matchAll(/useQuery(<[^>]*>)?\(\{([\s\S]*?)\}\)/g)) expect(match[2], name(path)).toMatch(/gcTime/);
    }
    expect(read(file("lib", "home", "queries.ts"))).toContain("HOME_GC_MS = 3 * 60_000");
  });

  it("probes My lessons' switch with one row", () => {
    expect(read(file("components", "home", "lessons-switch.tsx"))).toContain("fetchFamilyRequests(undefined, undefined, 1)");
  });

  it("reports a lesson from the classroom as a lesson (TUTORING_LESSON, the booking's id)", () => {
    const classroom = read(file("components", "lessons", "classroom-view.tsx"));
    expect(classroom).toContain('type: "TUTORING_LESSON", id: bookingId');
    expect(classroom).not.toContain("TUTOR_PROFILE");
  });

  it("puts only ids in an address", () => {
    const rules = read(file("lib", "home", "rules.ts"));
    expect(rules).toContain("export const requestHref = (requestId: string) => `/tutoring/home-requests/${requestId}`;");
    expect(rules).toContain("export const tutorRequestHref = (requestId: string) => `/tutor/home-requests/${requestId}`;");
    for (const path of SCREENS) {
      const source = read(path);
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) expect(match[1], name(path)).toMatch(/^$/);
      for (const match of source.matchAll(/router\.push\(([^)]*)\)/g)) expect(match[1], name(path)).toMatch(/^requestHref\(/);
    }
  });

  it("gives every page a fixed title and reads its ids only inside Suspense", () => {
    for (const path of PAGES) {
      const source = read(path);
      expect(source, name(path)).toMatch(/generateMetadata\(\)/);
      expect(source, name(path)).toMatch(/return \{ title: t\("[A-Za-z.]+"\) \}/);
      expect(source, name(path)).not.toMatch(/generateMetadata\(\{|generateMetadata\(props/);
      if (path.includes("[requestId]")) {
        expect(source, name(path)).toContain("await params");
        expect(source, name(path)).toContain("isUuid(requestId)");
      }
    }
  });
});
