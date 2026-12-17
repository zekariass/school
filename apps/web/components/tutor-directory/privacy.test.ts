import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the directory screens (M26): what a family searches for and what it reads about tutors stays in memory,
 * the page's address holds nothing but a tutor id, and there is no way to contact anybody (inquiries are not built).
 * Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const PAGES = ["app", "[locale]", "(app)", "tutor-directory"];

const SCREENS = [
  ...readdirSync(join(WEB, "components", "tutor-directory"))
    .filter((file) => /\.tsx?$/.test(file) && !file.includes(".test."))
    .map((file) => join(WEB, "components", "tutor-directory", file)),
  ...["queries.ts", "view.ts", "types.ts"].map((file) => join(WEB, "lib", "tutor-directory", file)),
  join(WEB, ...PAGES, "page.tsx"),
  join(WEB, ...PAGES, "[tutorId]", "page.tsx"),
];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

describe("what the directory screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["write what is searched into the address", /useSearchParams|useRouter|router\.|window\.history|location\.(search|hash|href|assign|replace)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink or make links out of text", /dangerouslySetInnerHTML|innerHTML|linkify|PlainText/],
    ["write anything to the API", /\.(POST|PUT|PATCH|DELETE)\(|useMutation/],
    // M27c: contact goes only through the one component of the inquiry screens (tested below), never a link or a detail of the tutor.
    ["offer a way around the platform", /mailto:|tel:|\/messages/i],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("reaches the inquiry screens only through their two components, which decide from the API's capabilities", () => {
    for (const path of SCREENS) {
      const source = read(path);
      for (const match of source.matchAll(/from "@\/components\/tutor-inquiries\/([^"]*)"/g)) expect(["contact-tutor", "entry-card"], name(path)).toContain(match[1]);
    }
  });

  it("links only to the search and to a tutor by id", () => {
    for (const path of SCREENS) {
      const source = read(path);
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) expect(match[1], name(path)).toBe("/tutor-directory/${card.tutorId}");
      for (const match of source.matchAll(/href="([^"]*)"/g)) expect(match[1], name(path)).toBe("/tutor-directory");
    }
  });

  it("gives every query a short life or a staleness of its own", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const match of source.matchAll(/use(?:Infinite)?Query\(\{[\s\S]*?\}\)(?=;|\.)/g)) {
        expect(match[0], name(path)).toMatch(/gcTime: (DIRECTORY|TUTOR)_GC_MS|\.\.\.COUNTED_READ|\.\.\.metaQuery/);
      }
    }
  });

  it("never repeats a counted read by itself", () => {
    const queries = read(join(WEB, "lib", "tutor-directory", "queries.ts"));
    const counted = queries.slice(queries.indexOf("COUNTED_READ = {"), queries.indexOf("} as const;", queries.indexOf("COUNTED_READ = {")));
    expect(counted).toMatch(/gcTime: DIRECTORY_GC_MS/);
    expect(counted).toMatch(/refetchOnWindowFocus: false/);
    expect(counted).toMatch(/refetchOnReconnect: false/);
    expect(counted).toMatch(/retry: false/);
  });

  it("puts no name in a page title and checks the id of the address", () => {
    for (const path of SCREENS.filter((p) => p.endsWith("page.tsx"))) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
    expect(read(join(WEB, ...PAGES, "[tutorId]", "page.tsx"))).toMatch(/isUuid\(tutorId\)/);
  });
});
