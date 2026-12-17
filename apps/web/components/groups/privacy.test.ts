import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over group classes (M47w): a child's first name, the tutor a family chose, a roster of first names and age bands and
 * above all the classroom's seat token stay in memory and nowhere else. A roster entry carries no family, payment or contact;
 * the address of every page holds only ids; no search, filter or draft goes into storage, a title or a log; every mutation is
 * dropped at once. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const APP = join(WEB, "app", "[locale]");

const list = (dir: string, pattern: RegExp) =>
  readdirSync(dir)
    .filter((file) => pattern.test(file) && !file.includes(".test."))
    .map((file) => join(dir, file));

const PAGES = [
  join(APP, "(app)", "tutoring", "group-classes", "page.tsx"),
  join(APP, "(app)", "tutoring", "group-classes", "[classId]", "page.tsx"),
  join(APP, "(app)", "tutoring", "group-classes", "[classId]", "enrol", "page.tsx"),
  join(APP, "(app)", "tutoring", "group-enrolments", "page.tsx"),
  join(APP, "(app)", "tutoring", "group-enrolments", "[enrolmentId]", "page.tsx"),
  join(APP, "(app)", "tutoring", "group-places", "[placeId]", "page.tsx"),
  join(APP, "(app)", "tutor", "group-classes", "page.tsx"),
  join(APP, "(app)", "tutor", "group-sections", "[sectionId]", "page.tsx"),
  join(APP, "(platform)", "platform", "tutoring", "groups", "page.tsx"),
  join(APP, "(platform)", "platform", "tutoring", "groups", "[sectionId]", "page.tsx"),
];
const CONSOLE = ["groups-sections-view.tsx", "groups-section-detail.tsx"].map((file) => join(WEB, "components", "console", file));
const TUTORING = ["group-classes-view.tsx", "group-class-card.tsx"].map((file) => join(WEB, "components", "tutoring", file));
const SCREENS = [...list(join(WEB, "components", "groups"), /\.tsx?$/), ...list(join(WEB, "lib", "groups"), /\.ts$/), ...CONSOLE, ...TUTORING];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);
const file = (...parts: string[]) => join(WEB, ...parts);

describe("what the group class screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read or write the page's own address", /useSearchParams|window\.history|location\.(search|hash|replace)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink or make links out of text", /dangerouslySetInnerHTML|innerHTML|linkify|PlainText/],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
    ["offer a way around the platform", /mailto:|tel:/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) {
      // `pages` only: the confirm page reads its `section` parameter in the page file, never in a screen.
      expect(read(path), name(path)).not.toMatch(pattern);
    }
  });

  it("puts only ids (and the words group, host and watch for the classroom) in an address", () => {
    const rules = read(file("lib", "groups", "rules.ts"));
    expect(rules).toContain("export const groupClassHref = (classId: string) => `/tutoring/group-classes/${classId}`;");
    expect(rules).toContain("`/tutoring/group-classes/${classId}/enrol?section=${sectionId}`");
    expect(rules).toContain("export const enrolmentHref = (enrolmentId: string) => `/tutoring/group-enrolments/${enrolmentId}`;");
    expect(rules).toContain("export const tutorSectionHref = (sectionId: string) => `/tutor/group-sections/${sectionId}`;");
    expect(rules).toMatch(/const query: Record<string, string> = \{ group: "1" \};/);
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) {
        expect(match[1], name(path)).toMatch(/^(\/tutor-directory\/\$\{[A-Za-z.]*[iI]d\})$/);
      }
      // A client-side push only to a path built from an id by a helper.
      for (const match of source.matchAll(/router\.push\(([^)]*)\)/g)) expect(match[1], name(path)).toMatch(/^(enrolmentHref\(|placeHref\(|PAYMENT_RETURN_PATH)/);
    }
  });

  it("gives every page a fixed title and reads its ids only inside Suspense", () => {
    for (const path of PAGES) {
      const source = read(path);
      expect(source, name(path)).toMatch(/export async function generateMetadata\(\)/);
      if (/\[(classId|enrolmentId|sectionId|placeId)\]/.test(path)) expect(source, name(path)).toMatch(/isUuid|parseEnrolLink/);
    }
  });

  it("gives every query a short life, never repeats a counted read by itself and drops every mutation at once", () => {
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      for (const match of source.matchAll(/use(?:Infinite)?Query\(\{[\s\S]*?\}\)(?=;|\.)/g)) {
        expect(match[0], name(path)).toMatch(/gcTime: (GROUPS|GROUPS_OPS|LEARNERS|TUTORING|DIRECTORY|TUTOR|0)(_GC_MS)?|\.\.\.GROUP_COUNTED_READ/);
        expect(match[0], name(path)).toMatch(/retry: false|\.\.\.GROUP_COUNTED_READ/);
      }
      for (const match of source.matchAll(/useMutation\(\{[\s\S]*?\n\s*\}\)/g)) expect(match[0], name(path)).toMatch(/gcTime: 0/);
    }
    const queries = read(file("lib", "groups", "queries.ts"));
    expect(queries).toMatch(/GROUPS_GC_MS = 3 \* 60_000/);
    expect(queries).toMatch(/GROUPS_OPS_GC_MS = 60_000/);
    // The tutor-side and family forms use `useTutorMutation`, which is `gcTime: 0` by construction.
    expect(read(file("components", "tutors", "shared.tsx"))).toMatch(/useMutation\(\{\s*gcTime: 0/);
  });

  it("reads the console's section once and keeps nothing of it", () => {
    const detail = read(file("components", "console", "groups-section-detail.tsx"));
    expect(detail).toMatch(/gcTime: 0,\s*staleTime: Infinity,\s*refetchOnWindowFocus: false,\s*refetchOnReconnect: false,\s*retry: false/);
  });

  it("keeps names, drafts and texts out of every query key (ids, scopes, filters and cursors only)", () => {
    const keys = read(file("lib", "groups", "queries.ts"));
    const body = keys.slice(keys.indexOf("export const gk"), keys.indexOf("const api"));
    expect(body).not.toMatch(/name|draft|text|note|title|reason|token|learner/i);
  });

  it("keeps the search and its filters in component state: no storage, no address, the tutor chosen only by id", () => {
    const view = read(file("components", "tutoring", "group-classes-view.tsx"));
    expect(view).toMatch(/useState<GroupFilterDraft>/);
    expect(view).toMatch(/useState<GroupSearchParams>/);
    expect(view).not.toMatch(/router|navigate|pathname|URLSearchParams/);
  });
});

describe("a roster is first names, age bands and grades", () => {
  it("draws only those members of a roster entry and the state of the place", () => {
    const source = read(file("components", "groups", "tutor-section-detail.tsx"));
    const roster = source.slice(source.indexOf("function Roster"));
    const members = [...roster.matchAll(/entry\.(\w+)/g)].map((m) => m[1]);
    expect(new Set(members)).toEqual(new Set(["enrolmentId", "firstName", "ageBand", "gradeLabel", "status"]));
    // The attendance marks come from `attended(entry, seq)`, which reads `attendedSessions` and nothing else.
    expect(read(file("lib", "groups", "rules.ts"))).toContain("(entry.attendedSessions ?? []).includes(seq)");
    expect(roster).not.toMatch(/bookedBy|paymentId|learnerId|userId|email|phone|address|family|guardian/i);
  });

  it("shows the console a section by ids and states only", () => {
    const detail = read(file("components", "console", "groups-section-detail.tsx"));
    expect(detail).not.toMatch(/bookedBy|learnerId|paymentId|firstName|displayName/);
  });
});

describe("the venue of a class at a place (M47d)", () => {
  const reveal = read(file("components", "groups", "venue-reveal.tsx"));
  const form = read(file("components", "groups", "venue-form.tsx"));
  const venueLib = read(file("lib", "groups", "venue.ts"));

  it("is read only from a one-shot mutation that is dropped at once, copied into component state and reset, never a query", () => {
    expect(venueLib).toMatch(/gcTime: 0, retry: false, mutationFn: read/);
    expect(reveal).toMatch(/useMutation\(venueReadOptions\(/);
    expect(reveal).toMatch(/read\.reset\(\)/);
    for (const path of SCREENS.filter((p) => p.endsWith(".tsx"))) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/useQuery\(\{[^}]*(readFamilyVenue|readTutorVenue)/);
      if (!path.endsWith("venue-reveal.tsx")) expect(source, name(path)).not.toMatch(/readFamilyVenue|readTutorVenue/);
    }
  });

  it("leaves the screen when it is hidden, put away or left, and is never printed", () => {
    expect(reveal).toMatch(/pagehide/);
    expect(reveal).toMatch(/visibilitychange/);
    expect(reveal).toMatch(/print:hidden/);
  });

  it("keeps the typed venue out of every cache: the mutation is reset after every outcome and the field is not remembered by the browser", () => {
    expect(form).toMatch(/saveAddressThrough\(\{ run: save\.mutateAsync, reset: save\.reset \}/);
    expect(form).toMatch(/autoComplete="off"/);
    expect(form).toMatch(/spellCheck=\{false\}/);
    expect(venueLib).toMatch(/venueSaveOptions[\s\S]*gcTime: 0, retry: false/);
  });

  it("puts only ids in the address of a place and never a venue, an area or a name in a title", () => {
    const places = read(file("lib", "groups", "places.ts"));
    expect(places).toContain("export const placeHref = (placeId: string) => `/tutoring/group-places/${placeId}`;");
    expect(read(file("app", "[locale]", "(app)", "tutoring", "group-places", "[placeId]", "page.tsx"))).toMatch(/title: t\("pageTitle"\)/);
  });

  it("shows a tutor's roster of requests as first name, age band and grade only", () => {
    const source = read(file("components", "groups", "tutor-places.tsx"));
    const members = [...source.matchAll(/entry\.(\w+)/g)].map((m) => m[1]);
    expect(new Set(members)).toEqual(new Set(["placeId", "firstName", "gradeLabel", "status", "ageBand", "answerBy"]));
    expect(source).not.toMatch(/bookedBy|requestedBy|paymentId|learnerId|userId|email|phone|address|family|guardian|venue/i);
  });
});

describe("the classroom's token", () => {
  const classroom = read(file("components", "lessons", "classroom-view.tsx"));

  it("is asked for in one place, by a mutation that is dropped at once, and copied into component state", () => {
    const calls = SCREENS.filter((path) => /joinGroupSession\(/.test(read(path)) && !path.endsWith("queries.ts"));
    expect(calls.map(name)).toEqual([]);
    expect(classroom).toMatch(/useMutation\(\{\s*gcTime: 0,\s*mutationFn: \(\) => \(group \? joinGroupSession\(bookingId, watch\) : joinLesson\(bookingId, watch\)\)/);
    // The group screens only link to the classroom: they never read a token.
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(/\.token\b|joinLesson|authToken/);
  });
});
