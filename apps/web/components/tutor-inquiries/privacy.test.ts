import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the tutor inquiry screens (M27c): a conversation between a family and a tutor is about a child's lessons.
 * What it holds (words, the age band, the subject, the tutor's name) stays in TanStack memory and component state, briefly;
 * the address holds an inquiry id only; text is never made into a link; the screens never decide who may contact whom.
 * Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const PAGES = ["app", "[locale]", "(app)", "tutor-inquiries"];

const files = (dir: string) =>
  readdirSync(dir)
    .filter((file) => /\.tsx?$/.test(file) && !file.includes(".test."))
    .map((file) => join(dir, file));

const SCREENS = [
  ...files(join(WEB, "components", "tutor-inquiries")),
  ...files(join(WEB, "lib", "tutor-inquiries")),
  join(WEB, "components", "tutors", "terms-gate.tsx"),
  join(WEB, "components", "moderation", "tutor-case-read.tsx"),
  join(WEB, ...PAGES, "page.tsx"),
  join(WEB, ...PAGES, "[inquiryId]", "page.tsx"),
];

/** The source without comments (a comment may talk about a toast; code may not use one). */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

/** The source of every call `callee(...)`, found by balancing the brackets (not by guessing where it ends). */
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

describe("what the tutor inquiry screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["write what they hold into the address", /useSearchParams|router\.replace|window\.history|location\.(search|hash|href|assign|replace)|searchParams/],
    ["change the page title", /document\.title/],
    ["show a toast", /\btoast\b|useSubmit/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink or make links out of text", /dangerouslySetInnerHTML|innerHTML|linkify|PlainText|messageSegments/],
    ["offer a way around the platform", /mailto:|tel:|sms:|wa\.me|href=\{message|href=\{notice/],
    ["name a country, currency or zone", /["'](ET|ETB|\+251|Africa\/[A-Za-z_]+)["']/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(pattern);
    }
  });

  it("navigates only to the inbox, the directory and an inquiry by id", () => {
    for (const path of SCREENS) {
      const source = read(path);
      for (const match of source.matchAll(/href=\{`([^`]*)`\}/g)) expect(match[1], name(path)).toBe("/tutor-inquiries/${summary.id}");
      for (const match of source.matchAll(/href="([^"]*)"/g)) expect(["/tutor-inquiries", "/tutor-directory"], name(path)).toContain(match[1]);
      for (const match of source.matchAll(/router\.push\(([^)]*)\)/g)) expect(match[1], name(path)).toBe("`/tutor-inquiries/${view.summary.id}`");
    }
  });

  it("gives every query a short life, and the messages none", () => {
    const hooks = read(join(WEB, "components", "tutor-inquiries", "use-inquiries.ts"));
    const queries = [...calls(hooks, "useQuery"), ...calls(hooks, "useInfiniteQuery")];
    expect(queries.length).toBeGreaterThanOrEqual(5);
    for (const call of queries) expect(call).toMatch(/gcTime: (INQUIRY_GC_MS|MESSAGES_GC_MS)/);
    expect(calls(hooks, "useInfiniteQuery").find((call) => call.includes("tik.messages(inquiryId)"))).toMatch(/gcTime: MESSAGES_GC_MS/);
    // The terms of a tutor are the only other query of these screens: a few minutes, memory only.
    const terms = calls(read(join(WEB, "components", "tutors", "terms-gate.tsx")), "useQuery");
    expect(terms).toHaveLength(1);
    expect(terms[0]).toMatch(/gcTime: TUTOR_GC_MS/);
    const keys = read(join(WEB, "lib", "tutor-inquiries", "keys.ts"));
    expect(keys).toMatch(/MESSAGES_GC_MS = 0/);
    // The key names hold ids and a role only: never a name, a subject or a word.
    const tik = keys.slice(keys.indexOf("export const tik"), keys.indexOf("};", keys.indexOf("export const tik")));
    expect(tik).not.toMatch(/name|subject|text|body|title|phone|email/i);
  });

  it("keeps every mutation out of the cache and every personal request out of a header", () => {
    const hooks = read(join(WEB, "components", "tutor-inquiries", "use-inquiries.ts"));
    const mutations = calls(hooks, "useMutation");
    expect(mutations.length).toBeGreaterThanOrEqual(6);
    for (const call of mutations) expect(call).toMatch(/gcTime: 0/);
    const queries = read(join(WEB, "lib", "tutor-inquiries", "queries.ts"));
    // The first message carries an Idempotency-Key (its request id); a later one is idempotent by its own id and sends no key.
    expect(queries.match(/Idempotency-Key/g)).toHaveLength(1);
    expect(queries).toMatch(/startInquiry = async \(body: StartRequest\) =>\s*unwrap\(await api\(\)\.POST\("\/api\/v1\/tutor-inquiries", \{ headers: \{ "Idempotency-Key": body\.clientRequestId \}, body \}\)\)/);
  });

  it("reads the moderator's case-bound read only on a press, never through a query, and keeps it in component state", () => {
    const source = read(join(WEB, "components", "moderation", "tutor-case-read.tsx"));
    expect(source).not.toMatch(/useQuery|useInfiniteQuery|setQueryData|prefetch/);
    expect(source).toMatch(/useMutation\(\{\s*gcTime: 0,/);
    expect(source).toMatch(/caseReadTutorInquiry\(conversationId/);
  });

  it("puts no name in a page title and checks the id of the address", () => {
    for (const path of SCREENS.filter((p) => p.endsWith("page.tsx"))) expect(read(path), name(path)).toMatch(/export async function generateMetadata\(\)/);
    expect(read(join(WEB, ...PAGES, "[inquiryId]", "page.tsx"))).toMatch(/isUuid\(inquiryId\)/);
  });

  it("draws every personal sentence through React: no client-written safety text", () => {
    // The notices come from the API (`NoticeCard` shows `content` as given); the catalog holds no notice text of its own.
    const notice = read(join(WEB, "components", "tutor-inquiries", "notice-card.tsx"));
    expect(notice).toMatch(/\{content\}/);
    expect(notice).not.toMatch(/useTranslations\("[^"]*"\)\("(content|body)"/);
  });

  it("ties the acknowledgement to the version shown and starts again when the version changes", () => {
    const dialog = read(join(WEB, "components", "tutor-inquiries", "start-dialog.tsx"));
    expect(dialog).toMatch(/checked=\{draft\.noticeSeenVersionId === notice\.versionId\}/);
    expect(dialog).not.toMatch(/noticeSeen:/);
    const terms = read(join(WEB, "components", "tutors", "terms-gate.tsx"));
    expect(terms).toMatch(/<AcceptTerms key=\{terms\.data\.versionId\}/);
    // The API says the notice in force changed: the new one is loaded.
    const hooks = read(join(WEB, "components", "tutor-inquiries", "use-inquiries.ts"));
    expect(hooks).toMatch(/hasProblemCode\(error, "tutor_inquiry\.notice_required"\)\) void queryClient\.invalidateQueries\(\{ queryKey: tik\.capabilities \}\)/);
  });

  it("gives every notice the language the API sent it in", () => {
    for (const [file, pattern] of [
      ["components/tutor-inquiries/start-dialog.tsx", /lang=\{notice\.languageCode\}/],
      ["components/tutor-inquiries/conversation-view.tsx", /lang=\{view\.safetyNotice\.languageCode\}/],
      ["components/tutors/terms-gate.tsx", /lang=\{terms\.languageCode\}/],
      ["components/tutors/terms-gate.tsx", /lang=\{terms\.data\.languageCode\}/],
    ] as const) expect(read(join(WEB, ...file.split("/"))), file).toMatch(pattern);
  });

  it("draws the tutor terms once on the page that gates several buttons", () => {
    const listing = read(join(WEB, "components", "tutors", "listing-tab.tsx"));
    expect(listing.match(/<TermsCard \/>/g)).toHaveLength(1);
    for (const file of ["listing-tab.tsx", "subscription-card.tsx"]) expect(read(join(WEB, "components", "tutors", file)), file).toMatch(/<TermsGate>/);
    expect(read(join(WEB, "components", "tutors", "subscription-card.tsx"))).not.toMatch(/TermsCard/);
  });

  it("marks the reported message in the case-bound read", () => {
    expect(read(join(WEB, "components", "moderation", "case-view.tsx"))).toMatch(/<ContentPanel caseId=\{caseId\} targetId=\{summary\?\.targetId\}/);
    expect(read(join(WEB, "components", "moderation", "content-panel.tsx"))).toMatch(/<TutorCaseRead caseId=\{caseId\} conversationId=\{content\.reviewConversationId\} targetId=\{targetId\}/);
  });
});
