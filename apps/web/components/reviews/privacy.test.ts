import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over reviews of tutors (M50w): what a family wrote about a lesson, the tutor's reply and a report about a review stay in
 * memory (TanStack, a few minutes) and nowhere else: not in storage, an address, the document title, a toast or a log. A review is
 * labelled by a role, a grade or age group and a subject, never by a name, so no screen reads or prints a learner's or an adult's
 * name, a phone number or an e-mail address from a review, and the words are plain text (no links, no markup).
 */
const WEB = join(import.meta.dirname, "..", "..");

const list = (dir: string, pattern: RegExp) =>
  readdirSync(dir)
    .filter((file) => pattern.test(file) && !file.includes(".test."))
    .map((file) => join(dir, file));

const SCREENS = [...list(join(WEB, "components", "reviews"), /\.tsx?$/), ...list(join(WEB, "lib", "reviews"), /\.ts$/)];

const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

describe("what the review screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the page's own address", /useSearchParams|window\.history|location\.(search|hash|replace)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink or make links out of the words", /dangerouslySetInnerHTML|innerHTML|linkify|PlainText|mailto:|tel:/],
    ["read a name, a surname, a phone number or an e-mail address", /firstName|displayName|givenName|surname|phone|email/i],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
  ])("does not %s", (what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("keeps what is typed and read in memory for minutes and never keeps a mutation's answer", () => {
    const queries = read(join(WEB, "lib", "reviews", "queries.ts"));
    expect(queries).toMatch(/REVIEWS_GC_MS = 3 \* 60_000/);
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      if (source.includes("useInfiniteQuery")) expect(source, name(path)).toContain("gcTime: REVIEWS_GC_MS");
      expect(source, name(path)).not.toMatch(/useMutation\(/);
    }
  });

  it("sends an Idempotency-Key only on the two creates (a review and a reply), never on an edit or a withdrawal", () => {
    const queries = read(join(WEB, "lib", "reviews", "queries.ts"));
    const keyed = [...queries.matchAll(/Idempotency-Key/g)].length;
    expect(keyed).toBe(2);
    expect(queries.match(/export async function (editReview|withdrawReview)[\s\S]*?\n}/g)?.join("")).not.toContain("Idempotency-Key");
  });

  it("reaches the directory only through the one reviews endpoint of a tutor, with the id in the path", () => {
    const queries = read(join(WEB, "lib", "reviews", "queries.ts"));
    expect(queries).toContain("/api/v1/tutor-directory/tutors/{tutorId}/reviews");
  });
});
