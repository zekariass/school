import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { FamilyNav } from "@/components/family/family-nav";
import { familyExamKeys, type FamilyExamCard } from "@/lib/exams/family/queries";
import { familyKeys } from "@/lib/family/queries";
import { FamilyExams } from "./family-exams";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/family/exams",
  useRouter: () => ({ push: () => undefined }),
}));

const LOCALES = ["en", "am"] as const;

function render(ui: React.ReactNode, locale: "en" | "am", seed: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  const errors: string[] = [];
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]} timeZone="UTC" onError={(error) => errors.push(error.message)}>
      <QueryClientProvider client={client}>{ui}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
  expect(errors).toEqual([]);
  return html;
}

const count = (html: string, testId: string) => html.split(`data-testid="${testId}"`).length - 1;
const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: undefined }], pageParams: [undefined] });
const child = (id: string, given: string) => ({
  studentId: id,
  givenName: given,
  displayName: `${given} Bekele`,
  permissions: { canViewAcademics: true },
  schools: [{ schoolId: "sch-1", schoolName: "Sunrise", schoolSlug: "sunrise", classes: [] }],
});

const card = (over: Partial<FamilyExamCard> = {}): FamilyExamCard => ({
  sittingId: "s1", quizId: "q1", classId: "c1", title: "Midterm", state: "SCHEDULED", opensAt: "2026-12-20T08:00:00Z", closesAt: "2026-12-20T10:00:00Z",
  durationMinutes: 45, attempt: "NOT_STARTED", resultsPublished: false, reviewAvailable: false, timeZone: "UTC", serverTime: "2026-12-15T08:00:00Z", ...over,
});

const seeded = (items: FamilyExamCard[]) => (c: QueryClient) => {
  c.setQueryData(familyKeys.children, { children: [child("k1", "Abel")], pendingLinks: [] });
  c.setQueryData(familyExamKeys.cards("sch-1", "k1"), pages(items));
};

describe.each(LOCALES)("a guardian's exam list in %s", (locale) => {
  it("lists what is coming up and what is over, in two groups, and nothing that could be a question or a code", () => {
    const html = render(
      <FamilyExams />,
      locale,
      seeded([card(), card({ sittingId: "s2", title: "Old test", state: "CLOSED", attempt: "HANDED_IN", opensAt: "2026-11-01T08:00:00Z" })]),
    );
    expect(count(html, "family-exam-card")).toBe(2);
    expect(html).toContain("Midterm");
    expect(html).toContain("Old test");
    expect(html.indexOf("Midterm")).toBeLessThan(html.indexOf("Old test"));
    expect(html.toLowerCase()).not.toMatch(/access code|exam code|device|question|solution|answer key/);
  });

  it("links the published results only when the API says they are published", () => {
    expect(count(render(<FamilyExams />, locale, seeded([card({ state: "CLOSED", attempt: "HANDED_IN", resultsPublished: true })])), "family-exam-results")).toBe(1);
    const unpublished = render(<FamilyExams />, locale, seeded([card({ state: "CLOSED", attempt: "HANDED_IN" })]));
    expect(count(unpublished, "family-exam-results")).toBe(0);
    expect(render(<FamilyExams />, locale, seeded([card({ state: "CLOSED", resultsPublished: true })]))).toContain('href="/family/grades/k1"');
  });

  it("links the released answers only when the API says they are available, to the child's own review page", () => {
    const open = render(<FamilyExams />, locale, seeded([card({ state: "CLOSED", attempt: "HANDED_IN", resultsPublished: true, reviewAvailable: true })]));
    expect(count(open, "family-exam-answers")).toBe(1);
    expect(open).toContain('href="/family/quizzes/k1/sch-1/q1/review"');
    expect(count(render(<FamilyExams />, locale, seeded([card({ state: "CLOSED", attempt: "HANDED_IN", resultsPublished: true })])), "family-exam-answers")).toBe(0);
  });

  it("says plainly when there is nothing, and shows a chip for each of several children", () => {
    const empty = render(<FamilyExams />, locale, seeded([]));
    expect(count(empty, "family-exam-card")).toBe(0);
    const two = render(<FamilyExams />, locale, (c) => {
      c.setQueryData(familyKeys.children, { children: [child("k1", "Abel"), child("k2", "Beti")], pendingLinks: [] });
      c.setQueryData(familyExamKeys.cards("sch-1", "k1"), pages([card()]));
    });
    expect(count(two, "exams-child-k1")).toBe(1);
    expect(count(two, "exams-child-k2")).toBe(1);
  });

  it("offers nothing for a child whose link does not allow academics", () => {
    const html = render(<FamilyExams />, locale, (c) => {
      c.setQueryData(familyKeys.children, { children: [{ ...child("k1", "Abel"), permissions: { canViewAcademics: false } }], pendingLinks: [] });
    });
    expect(count(html, "family-exams")).toBe(0);
  });
});

describe("the family pill", () => {
  const hrefs = (html: string) => [...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1]);

  it("appears only once a child has an exam", () => {
    const base = (c: QueryClient) => c.setQueryData(familyKeys.children, { children: [child("k1", "Abel")], pendingLinks: [] });
    expect(hrefs(render(<FamilyNav />, "en", base))).not.toContain("/family/exams");
    const html = render(<FamilyNav />, "en", (c) => {
      base(c);
      c.setQueryData(familyExamKeys.any("sch-1", "k1"), { items: [card()] });
    });
    expect(hrefs(html)).toContain("/family/exams");
    expect(html).toContain("Exams");
  });
});
