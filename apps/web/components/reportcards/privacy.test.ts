import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the report card screens: names and documents never reach storage, the address bar, the title, a
 * log or a toast of their own, a signed link is asked for only on a click, and no mark or rank is handled at all.
 */
const WEB = join(import.meta.dirname, "..", "..");
const source = (dir: string) =>
  readdirSync(join(WEB, dir), { recursive: true, encoding: "utf8" })
    .filter((name) => /\.tsx?$/.test(name) && !/\.test\.tsx?$/.test(name))
    .map((name) => join(WEB, dir, name));

const PAGES = [
  ...source("app/[locale]/(app)/documents"),
  ...source("app/[locale]/(app)/family/documents"),
  ...source("app/[locale]/(app)/s/[school]/report-cards"),
];
const FILES = [...source("components/reportcards"), ...source("lib/reportcards"), ...PAGES];
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");

describe("what the report card screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the query string, the hash or the history", /useSearchParams|window\.history|location\.|router\.(push|replace)/],
    ["change the page title", /document\.title/],
    ["log", /console\.|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["prefetch a file or a link", /prefetch|useMediaUrl/],
    ["handle a mark, an average or a rank", /\b(score|average|rankVisibility|totalMarks)\b/],
    ["toast anything but a catalog sentence", /toast\.(error|warning|message)|toast\.success\((?!t\(|message\))/],
  ])("does not %s", (_what, pattern) => {
    for (const path of FILES) expect(read(path), relative(WEB, path)).not.toMatch(pattern);
  });

  it("saves files only under fixed names", () => {
    for (const path of FILES) {
      for (const match of read(path).matchAll(/saveBlob\(([^)]*)\)/g)) expect(match[1], relative(WEB, path)).toMatch(/^blob, "document-[a-z-]+\.pdf"$/);
    }
  });

  it("gives every mutation gcTime 0", () => {
    for (const path of FILES) {
      const text = read(path);
      const mutations = text.match(/useMutation\(/g)?.length ?? 0;
      expect(text.match(/gcTime: 0/g)?.length ?? 0, relative(WEB, path)).toBe(mutations);
    }
  });

  it("asks for a signed link only inside the one download, which only a mutation calls", () => {
    for (const path of FILES) {
      const text = read(path);
      if (!path.endsWith(join("lib", "reportcards", "queries.ts"))) expect(text, relative(WEB, path)).not.toMatch(/media\/\{id\}\/url|fetchOriginalUrl|fetchMediaUrl/);
      for (const match of text.matchAll(/downloadIssuedPdf\(/g)) {
        const before = text.slice(Math.max(0, match.index - 80), match.index);
        expect(before, relative(WEB, path)).toMatch(/mutationFn|function /);
      }
    }
  });

  it("takes every title from a fixed label", () => {
    for (const path of PAGES) expect(read(path), relative(WEB, path)).toMatch(/export async function generateMetadata\(\)/);
  });
});
