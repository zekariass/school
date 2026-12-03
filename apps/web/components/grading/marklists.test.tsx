import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { gk } from "@/lib/grading/queries";
import type { Amendment, Assessment, Marklist, MarklistSheet, PeriodResult, PeriodResults, Plan } from "@/lib/grading/types";
import { ClassGradesTab } from "./class-grades-tab";
import { ClassResultsView } from "./class-results";
import { MarklistView } from "./marklist-view";
import { PeriodGradesView } from "./period-grades";
import { PlanView } from "./plan-view";
import { ResultsList } from "./results-list";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a>,
  usePathname: () => "/grades",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "Africa/Nairobi", country: {} as never };
const S = SCHOOL.id;

function render(ui: React.ReactNode, seed: (client: QueryClient) => void = () => undefined, permissions: string[] = []) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={permissions} isTeacher isStaff={false}>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const plan = (over: Partial<Plan> = {}): Plan => ({
  id: "pl1",
  classId: "c1",
  subjectId: "m",
  academicPeriodId: "t1",
  status: "ACTIVE",
  version: 1,
  weightTotal: 100,
  components: [{ id: "k1", name: "Tests", componentType: "TEST", weightPct: 100, maxScore: 40, dropLowestN: 1, sortOrder: 0, assessments: 1 }],
  ...over,
});

const assessment: Assessment = { id: "a1", classId: "c1", title: "Term exam", assessmentType: "EXAM", status: "GRADING", version: 1, assessmentPlanComponentId: "k1", counts: { students: 2, marked: 2, absent: 0, excused: 0 } };

const seedPlan = (plans: Plan[]) => (c: QueryClient) => {
  c.setQueryData(gk.plans(S, "c1", "m", "t1"), plans);
  c.setQueryData(gk.gradebook(S, "c1", "m", "t1"), {
    classId: "c1",
    students: [],
    assessments: [{ id: "a1", title: "Term exam", assessmentType: "EXAM", status: "GRADING", canWrite: true }],
    results: [],
    periodGrades: [],
  });
};

describe("the assessment plan", () => {
  const view = (plans: Plan[], canEdit = true) => render(<PlanView schoolId={S} classId="c1" subjectId="m" periodId="t1" assessments={[assessment]} canEdit={canEdit} />, seedPlan(plans));

  it("asks for a subject and a period", () => {
    expect(render(<PlanView schoolId={S} classId="c1" subjectId="" periodId="" assessments={[]} canEdit />)).toContain("Choose a subject and a period");
  });

  it("offers a new plan only to those who grade", () => {
    expect(view([])).toContain('data-testid="plan-new"');
    expect(view([], false)).not.toContain('data-testid="plan-new"');
  });

  it("follows the plan's status: a draft is activated, a locked one cannot be deleted, assessments join an active one", () => {
    const draft = view([plan({ status: "DRAFT" })]);
    expect(draft).toContain('data-testid="plan-activate"');
    expect(draft).not.toContain('data-testid="plan-assessment"');
    const active = view([plan()]);
    expect(active).not.toContain('data-testid="plan-activate"');
    expect(active).toContain('data-testid="plan-assessment"');
    expect(active).toContain('data-testid="plan-delete"');
    const locked = view([plan({ status: "LOCKED" })]);
    expect(locked).toContain("Locked");
    expect(locked).not.toContain('data-testid="plan-delete"');
  });

  it("shows a reader no buttons", () => {
    expect(view([plan({ status: "DRAFT" })], false)).not.toMatch(/data-testid="plan-(edit|activate|delete)"/);
  });
});

const NOTHING = { submit: false, approve: false, publish: false, reopen: false, unpublish: false, requestAmendment: false };
const marklist = (over: Partial<Marklist> = {}): Marklist => ({
  id: "ml1",
  classId: "c1",
  subjectId: "m",
  academicPeriodId: "t1",
  planId: "pl1",
  status: "DRAFT",
  approvalRequired: false,
  can: NOTHING,
  version: 1,
  ...over,
});
const sheet = (m: Marklist): MarklistSheet => ({
  marklist: m,
  plan: plan(),
  students: [
    { studentId: "s2", displayName: "Zed Last" },
    { studentId: "s1", displayName: "Amina First" },
  ],
  rows: [{ studentId: "s1", components: [{ componentId: "k1", percent: 80, marks: 32, counted: 1 }], computedScore: 80, score: 80, gradeLabel: "A", periodGradeStatus: "DRAFT" }],
});

describe("the marklist", () => {
  const seed = (m: Marklist | null, amendments: Amendment[] = []) => (c: QueryClient) => {
    c.setQueryData(gk.plans(S, "c1", "m", "t1"), [plan()]);
    c.setQueryData(gk.marklists(S, "c1", "m", "t1"), m ? [m] : []);
    if (m) {
      c.setQueryData(gk.marklist(S, "c1", m.id), sheet(m));
      c.setQueryData(gk.amendments(S, "c1", m.id), amendments);
    }
  };
  const view = (m: Marklist | null, amendments: Amendment[] = [], permissions: string[] = []) =>
    render(<MarklistView schoolId={S} classId="c1" subjectId="m" periodId="t1" assessments={[assessment]} canOpen onShowPlan={() => undefined} />, seed(m, amendments), permissions);

  it("needs an active plan, and is opened by those who grade", () => {
    const none = render(<MarklistView schoolId={S} classId="c1" subjectId="m" periodId="t1" assessments={[]} canOpen onShowPlan={() => undefined} />, (c) => {
      c.setQueryData(gk.plans(S, "c1", "m", "t1"), [plan({ status: "DRAFT" })]);
      c.setQueryData(gk.marklists(S, "c1", "m", "t1"), []);
    });
    expect(none).toContain('data-testid="marklist-to-plan"');
    expect(none).not.toContain('data-testid="marklist-open"');
    expect(view(null)).toContain('data-testid="marklist-open"');
  });

  it("shows only the steps the API says the caller may take", () => {
    const steps = /data-testid="marklist-(submit|approve|publish|reopen|unpublish)"/g;
    expect(view(marklist()).match(steps)).toBeNull();
    expect(view(marklist({ can: { ...NOTHING, submit: true } })).match(steps)).toEqual(['data-testid="marklist-submit"']);
    expect(view(marklist({ status: "SUBMITTED", can: { ...NOTHING, approve: true, reopen: true } })).match(steps)).toEqual(['data-testid="marklist-approve"', 'data-testid="marklist-reopen"']);
    expect(view(marklist({ status: "PUBLISHED", can: { ...NOTHING, unpublish: true } })).match(steps)).toEqual(['data-testid="marklist-unpublish"']);
  });

  it("shows the sheet as sent, in the API's order, with the component marks and the label", () => {
    const html = view(marklist());
    expect(html.indexOf("Zed Last")).toBeLessThan(html.indexOf("Amina First"));
    expect(html).toContain("32 marks");
    expect(html).toContain("80%");
    expect(html).toContain(">A<");
  });

  const pending: Amendment = {
    id: "am1",
    marklistId: "ml1",
    studentId: "s1",
    target: "RESULT",
    assessmentId: "a1",
    newScore: 35,
    reasonCode: "RECHECK",
    status: "PENDING",
    requestedBy: "u2",
    requestedAt: "2026-12-01T10:00:00Z",
  };
  const published = marklist({ status: "PUBLISHED", can: { ...NOTHING, requestAmendment: true } });

  it("lets a second person with the right decide a proposal, never the requester", () => {
    const approver = view(published, [pending], ["school.grading.approve"]);
    expect(approver).toContain('data-testid="amendment-approve"');
    expect(approver).toContain("Term exam");
    expect(view(published, [pending])).not.toContain('data-testid="amendment-approve"');
    const own = view(published, [{ ...pending, requestedBy: "u1" }], ["school.grading.approve"]);
    expect(own).not.toContain('data-testid="amendment-approve"');
    expect(own).toContain("Somebody else has to decide your proposal.");
  });

  it("offers a proposal only where the API says so, and nothing before publication", () => {
    expect(view(published)).toContain('data-testid="amendment-new"');
    expect(view(marklist({ status: "PUBLISHED" }))).not.toContain('data-testid="amendment-new"');
    expect(view(marklist())).not.toContain('data-testid="amendments"');
  });
});

const row = (over: Partial<PeriodResult>): PeriodResult => ({ id: "r1", studentId: "s1", displayName: "Amina", status: "DRAFT", version: 1, promotionDecision: "NONE", averageScore: 70, totalScore: 210, ...over });
const results = (over: Partial<PeriodResults> = {}): PeriodResults => ({ classId: "c1", academicPeriodId: "t1", rankVisibility: "NONE", yearEnd: false, canManage: true, results: [row({})], ...over });

describe("the class results", () => {
  const view = (data: PeriodResults, canTakeBack = false) => render(<ClassResultsView schoolId={S} classId="c1" periodId="t1" canTakeBack={canTakeBack} />, (c) => c.setQueryData(gk.periodResults(S, "c1", "t1"), data));

  it("has no rank column where the school uses no ranks", () => {
    const html = view(results());
    expect(html).not.toContain('data-testid="results-class-rank"');
    expect(html).toContain("This school does not use ranks.");
  });

  it("shows the ranks the API sent, and the list in the API's order, never by rank", () => {
    const html = view(results({ rankVisibility: "STAFF", results: [row({ id: "r2", studentId: "s2", displayName: "Abel", classRank: 2, classSize: 2 }), row({ displayName: "Zed", classRank: 1, classSize: 2 })] }));
    expect(html.indexOf("Abel")).toBeLessThan(html.indexOf("Zed"));
    expect(html).toContain("2 of 2");
    expect(html).toContain("1 of 2");
  });

  it("follows canManage for working out, publishing and the homeroom's words", () => {
    expect(view(results({ canManage: false }))).not.toMatch(/data-testid="results-(compute|publish|homeroom)"/);
    expect(view(results())).toContain('data-testid="results-homeroom"');
  });

  it("takes published results back only for a manager, and never edits a published row", () => {
    const published = results({ results: [row({ status: "PUBLISHED" })] });
    expect(view(published)).not.toContain('data-testid="results-unpublish"');
    expect(view(published, true)).toContain('data-testid="results-unpublish"');
    expect(view(published)).not.toContain('data-testid="results-homeroom"');
  });

  it("shows the promotion only in the last period of the year", () => {
    expect(view(results())).not.toContain("Promotion");
    expect(view(results({ yearEnd: true, results: [row({ promotionDecision: "PROMOTED" })] }))).toContain("Promoted");
  });
});

describe("the class tab and the period grades with M40", () => {
  const cls = (over: Record<string, unknown> = {}) => ({ id: "c1", academicYearId: "y1", subjectIds: [], myMembership: "TEACHER", myTeacherRole: "LEAD", ...over }) as never;
  const seed = (c: QueryClient) => {
    c.setQueryData(gk.assessments(S, "c1", "all"), { pages: [{ items: [] }], pageParams: [undefined] });
  };

  it("offers the plan and the marklist to graders and the class results only to those who read the whole class", () => {
    const lead = render(<ClassGradesTab cls={cls()} />, seed);
    for (const v of ["plan", "marklist", "results"]) expect(lead).toContain(`data-testid="grades-view-${v}"`);
    expect(render(<ClassGradesTab cls={cls({ myTeacherRole: "SUBJECT_TEACHER" })} />, seed)).not.toContain('data-testid="grades-view-results"');
  });

  it("publishes a planned subject only through its marklist, and leaves final lines alone", () => {
    const html = render(<PeriodGradesView schoolId={S} classId="c1" subjectId="m" periodId="t1" canManage />, (c) => {
      c.setQueryData(gk.plans(S, "c1", "m", "t1"), [plan()]);
      c.setQueryData(gk.gradebook(S, "c1", "m", "t1"), { classId: "c1", students: [{ studentId: "s1", displayName: "A" }], assessments: [], results: [], periodGrades: [] });
      c.setQueryData(gk.periodGrades(S, "c1", "m", "t1"), [{ id: "p1", studentId: "s1", subjectId: "m", academicPeriodId: "t1", status: "FINAL", version: 1 }]);
    });
    expect(html).not.toMatch(/data-testid="period-(publish|unpublish|override)"/);
    expect(html).toContain('data-testid="period-planned"');
  });
});

describe("the period result a family reads", () => {
  const view = (over: Record<string, unknown>) =>
    render(<ResultsList schoolId={S} studentId="k1" />, (c) => {
      c.setQueryData(gk.familyResults(S, "k1"), { pages: [{ items: [] }], pageParams: [undefined] });
      c.setQueryData(gk.familyPeriods(S, "k1"), []);
      c.setQueryData(gk.familyPeriodResults(S, "k1"), [
        { classId: "c1", academicPeriodId: "t1", periodName: "Term 1", averageScore: 71.5, totalScore: 429, promotionDecision: "NONE", publishedAt: "2026-12-02T10:00:00Z", ...over },
      ]);
    });

  it("shows what was sent and no rank when none was sent", () => {
    const html = view({});
    expect(html).toContain("Average 71.5");
    expect(html).toContain("Total 429");
    expect(html.toLowerCase()).not.toContain("rank");
    expect(html).not.toContain("Promoted");
  });

  it("shows the child's own rank, conduct and comment when the API sends them", () => {
    const html = view({ classRank: 3, classSize: 28, conductLabel: "Good", homeroomComment: "<b>Well done</b>", promotionDecision: "PROMOTED" });
    expect(html).toContain("Class rank: 3 of 28");
    expect(html).toContain("Conduct: Good");
    expect(html).toContain("&lt;b&gt;Well done&lt;/b&gt;");
    expect(html).toContain("Promoted");
  });
});
