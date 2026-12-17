import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the family side of the tutor marketplace (M44w): a child's first name, age and grade ("My children"), the tutors
 * a family follows ("Saved") and the times it looked at stay in TanStack memory for a short while, and nowhere else. The
 * address of every page holds nothing but ids. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const APP = join(WEB, "app", "[locale]", "(app)");

const list = (dir: string, pattern: RegExp) =>
  readdirSync(dir)
    .filter((file) => pattern.test(file) && !file.includes(".test."))
    .map((file) => join(dir, file));

const SCREENS = [
  ...list(join(WEB, "components", "tutoring"), /\.tsx?$/),
  ...list(join(WEB, "lib", "tutoring"), /\.ts$/),
  ...["group-classes", "saved", "children"].map((dir) => join(APP, "tutoring", dir, "page.tsx")),
];
const PAGES = SCREENS.filter((path) => /[\\/]page\.tsx$/.test(path));

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

describe("what the family screens of the marketplace never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["write anything into the address", /useSearchParams|useRouter|router\.|window\.history|location\.(search|hash|assign|replace)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink or make links out of text", /dangerouslySetInnerHTML|innerHTML|linkify|PlainText/],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
    ["offer a way around the platform", /mailto:|tel:/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("builds the shared link from this site, the language and the tutor's id, and reads no part of the page's own address", () => {
    for (const path of SCREENS) {
      const source = read(path);
      if (path.endsWith("share-button.tsx")) {
        expect(source).toContain("window.location.origin");
        expect(source).toContain("/tutor-directory/${tutorId}");
        expect(source).not.toMatch(/location\.(href|search|hash|pathname)/);
      } else expect(source, name(path)).not.toMatch(/window\.location|document\.location/);
    }
  });

  it("links only to fixed pages of the tutors area, never with something a person typed", () => {
    const allowed = new Set(["/tutor-directory", "/tutoring/group-classes", "/tutoring/lessons", "/tutoring/saved", "/tutoring/children"]);
    for (const path of SCREENS) {
      const source = read(path);
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) expect(match[1], name(path)).toBe("/tutor-directory/${card.tutorId}");
      for (const match of source.matchAll(/href="([^"]*)"/g)) expect(allowed.has(match[1]!), `${name(path)} ${match[1]}`).toBe(true);
    }
  });

  it("gives every query a short life and never repeats a counted read by itself", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx") || p.endsWith("use-saved.ts"))) {
      const source = read(path);
      for (const match of source.matchAll(/use(?:Infinite)?Query\(\{[\s\S]*?\}\)(?=;|\.)/g)) {
        // The group classes' search spreads `GROUP_COUNTED_READ` (a short gcTime, no refetch, no retry: the API counts searches).
        expect(match[0], name(path)).toMatch(/gcTime: (TUTORING|LEARNERS|DIRECTORY|TUTOR)_GC_MS|\.\.\.GROUP_COUNTED_READ/);
        expect(match[0], name(path)).toMatch(/retry: false|\.\.\.GROUP_COUNTED_READ/);
      }
    }
    const queries = read(join(WEB, "lib", "tutoring", "queries.ts"));
    expect(queries).toMatch(/LEARNERS_GC_MS = 60_000/);
  });

  it("drops every mutation from memory at once", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx") || p.endsWith("use-saved.ts"))) {
      const source = read(path);
      for (const match of source.matchAll(/useMutation\(\{[\s\S]*?\n\s*\}\)/g)) expect(match[0], name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("keeps names, drafts and texts out of every query key (ids, numbers and instants only)", () => {
    const keys = read(join(WEB, "lib", "tutoring", "queries.ts"));
    const body = keys.slice(keys.indexOf("export const tgk"), keys.indexOf("const api"));
    expect(body).toMatch(/slots: \(tutorId: string, serviceId: string, duration: number, from: string\)/);
    expect(body).not.toMatch(/name|draft|text|note|query|title/i);
  });

  it("puts no name or search in a page title and takes no parameter of the address", () => {
    for (const path of PAGES) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
  });

  it("sends nothing about a child beyond the first name, the month and year of birth and a grade", () => {
    const learners = read(join(WEB, "lib", "tutoring", "learners.ts"));
    const body = learners.slice(learners.indexOf("export function createBody"), learners.indexOf("export function draftOf"));
    expect(body).toMatch(/kind: "OWN"/);
    expect(body).not.toMatch(/surname|lastName|photo|school|phone|address|email/i);
  });
});
