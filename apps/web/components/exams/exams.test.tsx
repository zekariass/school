import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { exk } from "@/lib/exams/staff/keys";
import type { Bank, LiveStatus, Sitting } from "@/lib/exams/staff/types";
import { examKeys } from "@/lib/exams/student/queries";
import type { ExamRunState } from "@/lib/exams/student/run";
import type { ExamCard, ExamSession } from "@/lib/exams/student/types";
import { BankPanel } from "./staff/bank-detail";
import { SittingPanel } from "./staff/sitting-section";
import { ExamCardList } from "./student/exam-list";
import { ExamPaperView } from "./student/exam-runner";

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
  usePathname: () => "/exams",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "Africa/Nairobi", country: { languageCodes: ["en"] } as never };
const LOCALES = ["en", "am"] as const;

function render(ui: React.ReactNode, locale: "en" | "am", seed: (client: QueryClient) => void = () => undefined) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  const errors: string[] = [];
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]} timeZone="UTC" onError={(error) => errors.push(error.message)}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={[]} isTeacher isStaff={false}>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
  expect(errors).toEqual([]);
  return html;
}

const count = (html: string, testId: string) => html.split(`data-testid="${testId}"`).length - 1;
const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: undefined }], pageParams: [undefined] });

const card = (over: Partial<ExamCard> = {}): ExamCard => ({
  sittingId: "s1", quizId: "q1", classId: "c1", title: "Midterm", state: "OPEN", opensAt: "2026-03-01T08:00:00Z", closesAt: "2026-03-01T10:00:00Z",
  durationMinutes: 45, accessCodeRequired: true, singleDevice: true, attempt: "NOT_STARTED", canStart: true, timeZone: "UTC", serverTime: "2026-03-01T08:00:00Z", ...over,
});

const sitting = (over: Partial<Sitting> = {}): Sitting => ({
  id: "s1", quizId: "q1", assessmentId: "a1", classId: "c1", opensAt: "2026-03-01T08:00:00Z", closesAt: "2026-03-01T10:00:00Z", durationMinutes: 45,
  graceSeconds: 10, singleDevice: true, shuffleQuestions: true, shuffleOptions: true, resultsRelease: "MANUAL", questionsPerPage: 5, allowedNetworks: [],
  accessCodeSet: true, state: "SCHEDULED", timeZone: "UTC", canManage: true, version: 1, ...over,
});

const live: LiveStatus = {
  state: "OPEN",
  questionCount: 10,
  serverTime: "2026-03-01T08:10:00Z",
  students: [
    { studentId: "st1", studentName: "A", state: "IN_PROGRESS", attemptId: "at1", answeredCount: 3, deadlineAt: "2026-03-01T08:50:00Z", signals: { focusLost: 2, offline: 1, deviceChanged: 1, lateSubmitRefused: 1 } },
    { studentId: "st2", studentName: "B", state: "NOT_STARTED", answeredCount: 0, signals: { focusLost: 0, offline: 0, deviceChanged: 0, lateSubmitRefused: 0 } },
  ],
};

describe.each(LOCALES)("the exam screens in %s", (locale) => {
  it("offer a student only what the card allows", () => {
    const list = (cards: ExamCard[]) => render(<ExamCardList userId="u1" schoolId="sch-1" />, locale, (c) => c.setQueryData(examKeys.cards("sch-1"), pages(cards)));
    expect(count(list([card()]), "exam-open")).toBe(1);
    expect(count(list([card({ state: "SCHEDULED", canStart: false })]), "exam-open")).toBe(0);
    expect(list([card()])).toContain('href="/exams/sch-1/s1"');
  });

  it("show a running paper with its time, page and saving state", () => {
    const session: ExamSession = {
      sittingId: "s1", quizId: "q1", attemptId: "at1", title: "Midterm", status: "IN_PROGRESS", startedAt: "2026-03-01T08:00:00Z",
      serverTime: "2026-03-01T08:00:00Z", questionCount: 2, answeredCount: 0, pageCount: 2, questionsPerPage: 1, lastSequence: 0,
    };
    const state: ExamRunState = {
      page: 1,
      pages: { 1: { attemptId: "at1", page: 1, pageCount: 2, answers: [], serverTime: "2026-03-01T08:00:00Z", questions: [{ id: "x", type: "SHORT_TEXT", prompt: "Name a planet", options: [], targets: [], points: 1 } as never] } },
      drafts: {}, initial: {}, baseline: 0, save: { status: "retrying" }, left: 59_000, held: {}, pageError: null, submitting: false, submitError: null,
      askUnsaved: false, keptOther: true, online: false, ended: null, dropped: false, signedOut: true,
    };
    const noop = async () => undefined;
    const run = { goTo: noop, retryPage: noop, change: noop, saveNow: async () => true, handIn: noop, dismissUnsaved: noop, takeBack: noop };
    const html = render(<ExamPaperView run={run} state={state} session={session} accessCodeRequired onLeave={noop} />, locale);
    for (const id of ["exam-timer", "exam-held", "exam-hand-in", "exam-save-status", "exam-signed-out"]) expect(count(html, id), id).toBe(1);
    expect(html).toContain("0:59");
  });

  it("show a sitting's steps only to those the API lets manage it", () => {
    const panel = (value: Sitting) =>
      render(<SittingPanel schoolId="sch-1" classId="c1" quizId="q1" sitting={value} canGrade />, locale, (c) => {
        c.setQueryData(exk.status("sch-1", "q1"), live);
        c.setQueryData(exk.accommodations("sch-1", "q1"), [{ studentId: "st1", studentName: "A", extraTimePct: 25, reasonCode: "OTHER", canRemove: true }]);
      });
    const manager = panel(sitting());
    for (const id of ["sitting-edit", "sitting-cancel", "access-code-new", "accommodations"]) expect(count(manager, id), id).toBe(1);
    expect(count(manager, "live-row")).toBe(2);
    const grader = panel(sitting({ canManage: false, state: "OPEN" }));
    for (const id of ["sitting-edit", "sitting-cancel", "access-code-new", "accommodations"]) expect(count(grader, id), id).toBe(0);
  });

  it("offer in a bank what its flags allow", () => {
    const bank: Bank = { id: "b1", platform: false, name: "Algebra", visibility: "PRIVATE", status: "ACTIVE", owned: true, canContribute: true, canManage: true, questionCount: 1, approvedCount: 0, createdAt: "2026-01-01T00:00:00Z" };
    const view = (value: Bank) =>
      render(<BankPanel schoolId="sch-1" bankId="b1" bank={value} languageCodes={["en"]} onBack={() => undefined} onOpenBank={() => undefined} />, locale, (c) =>
        c.setQueryData(exk.questions("sch-1", "b1", "", ""), pages([{ id: "q", type: "ESSAY", prompt: "Why?", points: 2, status: "DRAFT", questionVersion: 1, difficulty: 2, canEdit: value.canContribute, canApprove: value.canContribute }])),
      );
    const owner = view(bank);
    for (const id of ["question-new", "question-import", "bank-settings", "bank-question-row"]) expect(count(owner, id), id).toBe(1);
    const platform = view({ ...bank, platform: true, canContribute: false, canManage: false });
    for (const id of ["question-new", "question-import", "bank-settings"]) expect(count(platform, id), id).toBe(0);
    expect(count(platform, "bank-copy")).toBe(1);
  });
});
