import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { StudentNav } from "@/components/student/student-nav";
import { gk } from "@/lib/grading/queries";
import type { AssessmentResults, Capabilities } from "@/lib/grading/types";
import { qzk } from "@/lib/quizzes/keys";
import type { QuizDetail, QuizSummary } from "@/lib/quizzes/staff/types";
import type { PaperAttempt, QuizCard, Review } from "@/lib/quizzes/student/types";
import { AttemptsList } from "./staff/attempts-list";
import { QuestionsEditor } from "./staff/questions-editor";
import { QuizPanel } from "./staff/quiz-detail";
import { QuizzesView } from "./staff/quizzes-view";
import { AttemptScreen } from "./student/attempt-view";
import { QuizCardList } from "./student/quiz-list";
import { ReviewContent } from "./student/review-view";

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
  usePathname: () => "/quizzes",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "Africa/Nairobi", country: {} as never };

function render(ui: React.ReactNode, seed: (client: QueryClient) => void = () => undefined, locale: "en" | "am" = "en") {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={[]} isTeacher isStaff={false}>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: undefined }], pageParams: [undefined] });
const count = (html: string, testId: string) => html.split(`data-testid="${testId}"`).length - 1;

function card(over: Partial<QuizCard> = {}): QuizCard {
  return {
    quizId: "qz1", classId: "c1", title: "Fractions", state: "OPEN", attemptsAllowed: 2, attemptsUsed: 0, canStart: false, resultsPublished: false,
    reviewAvailable: false, serverTime: "2026-03-01T08:00:00Z", ...over,
  };
}

const cards = (list: QuizCard[]) => render(<QuizCardList schoolId="sch-1" />, (c) => c.setQueryData(qzk.cards("sch-1"), pages(list)));

describe("a student's quiz cards", () => {
  it("have exactly the buttons the card allows", () => {
    const plain = cards([card()]);
    for (const id of ["quiz-start", "quiz-continue", "quiz-review-link"]) expect(count(plain, id), id).toBe(0);
    expect(count(cards([card({ canStart: true })]), "quiz-start")).toBe(1);
    expect(cards([card({ inProgressAttemptId: "at-1" })])).toContain('href="/quizzes/sch-1/qz1/attempts/at-1"');
    const done = cards([card({ reviewAvailable: true, resultsPublished: true, state: "CLOSED" })]);
    expect(done).toContain('href="/quizzes/sch-1/qz1/review"');
    expect(done).toContain('href="/grades/sch-1"');
  });

  it("say when there is nothing", () => {
    expect(cards([])).toContain("No quizzes right now.");
  });
});

const paper: PaperAttempt = {
  attemptId: "at-1", quizId: "qz1", title: "Fractions", attemptNumber: 1, status: "IN_PROGRESS", startedAt: "2026-03-01T08:00:00Z",
  serverTime: "2026-03-01T08:00:00Z", deadlineAt: "2026-03-01T08:30:00Z",
  answers: [{ questionId: "q1", answer: { optionId: "b" } }],
  questions: [
    { id: "q1", type: "SINGLE_CHOICE", prompt: "Pick one", points: 2, options: [{ id: "a", text: "Half" }, { id: "b", text: "Third" }], targets: [] },
    { id: "q2", type: "MULTI_CHOICE", prompt: "Pick some", points: 1, options: [{ id: "c", text: "One" }, { id: "d", text: "Two" }], targets: [] },
    { id: "q3", type: "TRUE_FALSE", prompt: "True?", points: 1, options: [], targets: [] },
    { id: "q4", type: "SHORT_TEXT", prompt: "Name it", points: 1, options: [], targets: [] },
    { id: "q5", type: "NUMERIC", prompt: "How many", points: 1, options: [], targets: [] },
    { id: "q6", type: "ESSAY", prompt: "Explain", points: 5, options: [], targets: [] },
    { id: "q7", type: "MATCHING", prompt: "Match", points: 1, options: [{ id: "l1", text: "Dog" }], targets: [{ id: "r1", text: "Bark" }] },
    { id: "q8", type: "ORDERING", prompt: "Order", points: 1, options: [{ id: "x", text: "Second step" }, { id: "y", text: "First step" }], targets: [] },
  ],
};

const attemptScreen = (attempt: PaperAttempt, locale: "en" | "am" = "en") =>
  render(<AttemptScreen schoolId="sch-1" quizId="qz1" attemptId="at-1" />, (c) => c.setQueryData(qzk.paper("sch-1", "qz1", "at-1"), { attempt, receivedAt: performance.now() }), locale);

describe("the paper of an attempt", () => {
  it("shows every kind of question with native, labelled controls and what was saved", () => {
    const html = attemptScreen(paper);
    expect(html.match(/<fieldset/g)).toHaveLength(8);
    expect(html.match(/type="radio"/g)).toHaveLength(4);
    expect(html.match(/type="checkbox"/g)).toHaveLength(2);
    expect(html).toMatch(/type="radio"[^>]*checked=""/);
    expect(html).toContain('aria-label="Move Second step down"');
    expect(html).toContain('autoComplete="off"');
    expect(html).toContain("Answered: 1 of 8");
    expect(html).toContain('role="timer"');
    expect(html).toContain("Time left: 30:00");
    expect(html).toContain('aria-label="Go to question 1, answered"');
  });

  it("has no timer without a deadline", () => {
    const html = attemptScreen({ ...paper, deadlineAt: undefined });
    expect(html).not.toContain('role="timer"');
    expect(html).toContain("No time limit");
  });

  it("says only that it was handed in afterwards", () => {
    const html = attemptScreen({ ...paper, status: "SUBMITTED", questions: [], answers: [], autoSubmitted: true });
    expect(html).toContain("quiz-handed-in");
    expect(html).toContain("Time ran out");
    expect(html).not.toMatch(/score|correct/i);
  });

  it("is written in Amharic too", () => {
    expect(attemptScreen(paper, "am")).toContain("አስረክብ");
  });
});

describe("the review", () => {
  const review: Review = {
    quizId: "qz1", title: "Fractions", attemptId: "at-1", attemptNumber: 1, score: 1, maxScore: 3,
    questions: [
      { id: "q1", type: "SINGLE_CHOICE", prompt: "Pick", points: 2, options: [{ id: "a", text: "Half" }, { id: "b", text: "Third" }], targets: [], yourAnswer: { optionId: "b" }, correctAnswer: { optionId: "a" }, correct: false, pointsAwarded: 0, explanation: "Two halves." },
      { id: "q6", type: "ESSAY", prompt: "Explain", points: 1, options: [], targets: [], yourAnswer: { text: "Because" }, pointsAwarded: 1, feedback: "Well said" },
    ],
  };

  it("shows what the API released and nothing it did not", () => {
    const html = render(<ReviewContent review={review} />);
    for (const text of ["Third", "Half", "Two halves.", "Well said", "Score: 1 of 3", "Automatic check: not right"]) expect(html).toContain(text);
    expect(count(html, "review-released")).toBe(1);
    expect(html.split("Automatic check").length - 1).toBe(1);
    expect(render(<ReviewContent review={{ ...review, score: undefined }} />)).not.toContain("Score:");
  });
});

function detail(over: Partial<QuizDetail> = {}): QuizDetail {
  return {
    id: "qz1", assessmentId: "a1", classId: "c1", title: "Fractions", status: "DRAFT", attemptsAllowed: 1, shuffleQuestions: false, shuffleOptions: false,
    scoringPolicy: "BEST", answersRelease: "MANUAL", closed: false, answersReleased: false, assessmentStatus: "DRAFT", timeZone: "Africa/Nairobi", totalPoints: 2,
    attempts: { total: 0, inProgress: 0, submitted: 0, graded: 0 }, version: 1,
    questions: [{ id: "q1", type: "SINGLE_CHOICE", prompt: "Pick one", points: 2, sortOrder: 0, targets: [], options: [{ id: "a", text: "Half" }, { id: "b", text: "Third" }], key: { optionId: "a" } }],
    ...over,
  };
}

const column = (canWrite: boolean) => (c: QueryClient) => c.setQueryData(gk.assessmentResults("sch-1", "c1", "a1"), { canWrite, assessment: {}, results: [] } as unknown as AssessmentResults);

const panel = (quiz: QuizDetail, canWrite = true) =>
  render(
    <QuizPanel schoolId="sch-1" classId="c1" quizId="qz1" quiz={quiz} subjects={[]} periods={[]} onBack={() => undefined} onShowAssessments={() => undefined} onDirtyChange={() => undefined} />,
    column(canWrite),
  );

const buttons = (html: string) => ["quiz-edit", "quiz-delete", "quiz-give", "quiz-close", "quiz-release", "quiz-transfer"].filter((id) => count(html, id) > 0);

describe("the teacher's quiz", () => {
  it("offers the steps of its state, and none to someone who may not write", () => {
    expect(buttons(panel(detail()))).toEqual(["quiz-edit", "quiz-delete", "quiz-give"]);
    expect(buttons(panel(detail(), false))).toEqual([]);
    expect(buttons(panel(detail({ status: "PUBLISHED", assessmentStatus: "OPEN" })))).toEqual(["quiz-close"]);
    expect(buttons(panel(detail({ status: "PUBLISHED", closed: true, assessmentStatus: "GRADING" })))).toEqual(["quiz-release", "quiz-transfer"]);
  });

  it("edits the questions of a draft and only reads them afterwards", () => {
    expect(panel(detail())).toContain('data-testid="questions-editor"');
    const given = panel(detail({ status: "PUBLISHED", assessmentStatus: "OPEN" }));
    expect(given).not.toContain('data-testid="questions-editor"');
    expect(given).toContain('data-testid="questions-list"');
    expect(given).toContain("Half");
  });

  it("labels every control of the editor", () => {
    const html = render(<QuestionsEditor schoolId="sch-1" classId="c1" quiz={detail()} onDirtyChange={() => undefined} />);
    expect(html).toContain('aria-label="Choice 1 is correct"');
    expect(html).toContain('aria-label="Choice 2"');
    expect(html).toContain('aria-label="Remove question 1"');
  });

  it("lists the quizzes of the class, offering a new one only to those who may write", () => {
    const summary: QuizSummary = { id: "qz1", assessmentId: "a1", classId: "c1", title: "Fractions", status: "PUBLISHED", closed: false, questionCount: 3, attempts: { total: 4, inProgress: 0, submitted: 2, graded: 2 } };
    const view = (canCreate: boolean) =>
      render(
        <QuizzesView classId="c1" subjects={[]} periods={[]} subjectId="" periodId="" canCreate={canCreate} onShowAssessments={() => undefined} onDirtyChange={() => undefined} />,
        (c) => c.setQueryData(qzk.list("sch-1", "c1"), pages([summary])),
      );
    expect(view(true)).toContain("2 waiting for marking");
    expect(count(view(true), "quiz-new")).toBe(1);
    expect(count(view(false), "quiz-new")).toBe(0);
  });

  it("lists attempts with the API's score, and opens none that is still running", () => {
    const html = render(<AttemptsList schoolId="sch-1" classId="c1" quizId="qz1" canGrade />, (c) =>
      c.setQueryData(qzk.attempts("sch-1", "c1", "qz1"), [
        { id: "t1", studentId: "s1", studentName: "Amina", attemptNumber: 1, status: "SUBMITTED", startedAt: "x", autoSubmitted: false, pendingGrading: 2, version: 1 },
        { id: "t2", studentId: "s2", studentName: "Chaltu", attemptNumber: 1, status: "IN_PROGRESS", startedAt: "x", autoSubmitted: false, pendingGrading: 0, version: 1 },
      ]),
    );
    expect(count(html, "attempt-row")).toBe(2);
    expect(count(html, "attempt-open")).toBe(1);
    expect(html).toContain("2 to mark");
    expect(html).toContain("No score yet");
  });
});

describe("the quizzes pill", () => {
  const nav = (capabilities: Partial<Capabilities> | null) =>
    render(<StudentNav schools={[{ schoolId: "sch-1", studentId: "s1" }]} />, (c) => {
      if (capabilities) c.setQueryData(gk.capabilities("sch-1"), capabilities);
    });

  it("appears only once the API says the student's school has grading on", () => {
    expect(nav(null)).not.toContain('href="/quizzes"');
    expect(nav({ enabled: false, student: true })).not.toContain('href="/quizzes"');
    expect(nav({ enabled: true, student: false, guardian: true })).not.toContain('href="/quizzes"');
    expect(nav({ enabled: true, student: true })).toContain('href="/quizzes"');
  });
});
