import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { FamilyNav } from "@/components/family/family-nav";
import { SchoolProvider } from "@/components/school/school-context";
import { StudentNav } from "@/components/student/student-nav";
import { familyKeys } from "@/lib/family/queries";
import { gk } from "@/lib/grading/queries";
import type { Assessment, Capabilities, FamilyPeriodGrade, FamilyResult, Gradebook, PeriodGrade, Rubric, Scheme } from "@/lib/grading/types";
import { ClassGradesTab } from "./class-grades-tab";
import { GradebookGrid } from "./gradebook-grid";
import { PeriodGradesView } from "./period-grades";
import { ResultsList } from "./results-list";
import { ResultsTabs } from "./results-tabs";
import { RubricsView } from "./rubrics-view";
import { SchemesView } from "./schemes-view";
import { StatusBadge } from "./badges";
import { FamilyResults, StudentResults } from "./student-results";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/grades",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "Africa/Nairobi", country: {} as never };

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

const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: undefined }], pageParams: [undefined] });

function assessment(over: Partial<Assessment> = {}): Assessment {
  return { id: "a1", classId: "c1", title: "Term exam", assessmentType: "EXAM", status: "DRAFT", version: 1, maxScore: 40, weight: 30, counts: { students: 2, marked: 1, absent: 0, excused: 0 }, ...over };
}

const STUDENTS = [
  { studentId: "s1", displayName: "Amina Bekele" },
  { studentId: "s2", displayName: "Chaltu Dawit" },
];

function gradebook(): Gradebook {
  return {
    classId: "c1",
    students: STUDENTS,
    assessments: [
      { id: "a1", title: "Term exam", assessmentType: "EXAM", status: "GRADING", canWrite: true, maxScore: 40 },
      { id: "a2", title: "Project", assessmentType: "PROJECT", status: "GRADING", canWrite: true, maxScore: 20 },
      { id: "a3", title: "Other subject", assessmentType: "EXAM", status: "GRADING", canWrite: false, maxScore: 10 },
      { id: "a4", title: "Published quiz", assessmentType: "EXAM", status: "PUBLISHED", canWrite: true, maxScore: 10 },
    ],
    results: [
      { assessmentId: "a1", studentId: "s1", score: 31.5, absent: false, excused: false, status: "DRAFT", version: 2, rubricScores: [] },
      { assessmentId: "a1", studentId: "s2", absent: true, excused: false, status: "DRAFT", version: 1, rubricScores: [] },
      { assessmentId: "a3", studentId: "s1", score: 7, absent: false, excused: false, status: "DRAFT", version: 1, rubricScores: [] },
      { assessmentId: "a4", studentId: "s1", score: 9, absent: false, excused: false, status: "PUBLISHED", version: 1, rubricScores: [] },
    ],
    periodGrades: [],
  };
}

function grid(assessments: Assessment[] = [assessment(), assessment({ id: "a2", title: "Project", rubricId: "r1", maxScore: 8, assessmentType: "PROJECT" })]) {
  return render(<GradebookGrid schoolId={SCHOOL.id} classId="c1" subjectId="" periodId="" assessments={assessments} subjects={[]} periods={[]} canManage={false} />, (c) =>
    c.setQueryData(gk.gradebook(SCHOOL.id, "c1", "", ""), gradebook()),
  );
}

describe("the gradebook grid", () => {
  it("has a row per student and a labelled cell per mark, with what is stored", () => {
    const html = grid();
    expect(html).toContain("Amina Bekele");
    expect(html).toContain("Chaltu Dawit");
    expect(html).toContain('aria-label="Amina Bekele, Term exam"');
    expect(html).toContain('value="31.5"');
    // an absent mark shows as the letter the teacher types
    expect(html).toContain('value="A"');
  });

  it("makes only the columns the API says are writable, and not a published one, editable", () => {
    const html = grid();
    // a1 is typed into (2 inputs); a2 has a rubric (2 buttons); a3 is another teacher's and a4 is published: read only
    expect(html.match(/<input/g)).toHaveLength(2);
    expect(html.match(/data-testid="grid-readonly"/g)).toHaveLength(4);
    expect(html).toContain("Choose…");
  });

  it("shows the headers as buttons with the maximum and the status in words", () => {
    const html = grid();
    expect(html.match(/data-testid="grid-column"/g)).toHaveLength(4);
    expect(html).toContain("out of 40");
    expect(html).toContain("Published");
    expect(html).toContain("Being marked");
  });

  it("explains the keys and starts with nothing to save", () => {
    const html = grid();
    expect(html).toContain("A for absent, E for excused");
    expect(html).toContain("No changes");
    expect(html).toMatch(/data-testid="grid-save"[^>]*disabled|disabled[^>]*data-testid="grid-save"/);
  });

  it("says why when there is nothing to grade", () => {
    const html = render(<GradebookGrid schoolId={SCHOOL.id} classId="c1" subjectId="m" periodId="" assessments={[]} subjects={[]} periods={[]} canManage={false} />, (c) =>
      c.setQueryData(gk.gradebook(SCHOOL.id, "c1", "m", ""), { ...gradebook(), assessments: [] }),
    );
    expect(html).toContain("no assessments");
  });
});

describe("the class tab", () => {
  const cls = (over: Record<string, unknown> = {}) => ({ id: "c1", academicYearId: "y1", subjectIds: [], myMembership: "TEACHER", myTeacherRole: "LEAD", ...over }) as never;
  const seed = (client: QueryClient) => {
    client.setQueryData(gk.assessments(SCHOOL.id, "c1", "all"), pages([assessment()]));
    client.setQueryData(gk.gradebook(SCHOOL.id, "c1", "", ""), gradebook());
  };

  it("offers a new assessment to the teachers who may grade, and not to an assistant", () => {
    expect(render(<ClassGradesTab cls={cls()} />, seed)).toContain('data-testid="assessment-new"');
    expect(render(<ClassGradesTab cls={cls({ myTeacherRole: "ASSISTANT" })} />, seed)).not.toContain('data-testid="assessment-new"');
  });

  it("offers it to a manager who is no teacher of the class, from the API's capabilities", () => {
    const html = render(<ClassGradesTab cls={cls({ myMembership: undefined, myTeacherRole: undefined })} />, (c) => {
      seed(c);
      c.setQueryData(gk.capabilities(SCHOOL.id), { enabled: true, canManage: true, canReadAll: true, guardian: false, student: false, teaches: false } satisfies Capabilities);
    });
    expect(html).toContain('data-testid="assessment-new"');
  });

  it("opens on the gradebook and offers the other two views", () => {
    const html = render(<ClassGradesTab cls={cls()} />, seed);
    expect(html).toContain('data-testid="gradebook"');
    for (const view of ["grid", "assessments", "period"]) expect(html).toContain(`data-testid="grades-view-${view}"`);
  });

  it("names every status in words", () => {
    for (const status of ["DRAFT", "OPEN", "GRADING", "PUBLISHED"] as const) {
      const html = render(<StatusBadge status={status} />);
      expect(html).toContain(`data-status="${status}"`);
      expect(html).toContain(messages.en.school.grading.status[status]);
    }
  });
});

describe("the period grades", () => {
  const line = (over: Partial<PeriodGrade>): PeriodGrade => ({ id: "p1", academicPeriodId: "t1", studentId: "s1", subjectId: "m", status: "DRAFT", version: 1, computedScore: 78.5, score: 78.5, gradeLabel: "B", ...over });
  const seed = (lines: PeriodGrade[]) => (client: QueryClient) => {
    client.setQueryData(gk.gradebook(SCHOOL.id, "c1", "m", "t1"), gradebook());
    client.setQueryData(gk.periodGrades(SCHOOL.id, "c1", "m", "t1"), lines);
  };
  const view = (lines: PeriodGrade[], canManage = false) => render(<PeriodGradesView schoolId={SCHOOL.id} classId="c1" subjectId="m" periodId="t1" canManage={canManage} />, seed(lines));

  it("asks for a subject and a period before showing anything", () => {
    const html = render(<PeriodGradesView schoolId={SCHOOL.id} classId="c1" subjectId="" periodId="" canManage={false} />);
    expect(html).toContain("Choose a subject and a period");
  });

  it("lists every student with the worked out score, the override with its reason and the label", () => {
    const html = view([line({}), line({ id: "p2", studentId: "s2", computedScore: 50, finalScore: 60, overrideReasonCode: "EXTRA_WORK", score: 60, gradeLabel: "C" })]);
    expect(html.match(/data-testid="period-line"/g)).toHaveLength(2);
    expect(html).toContain("78.5");
    expect(html).toContain("Extra work");
    expect(html).toContain(">C<");
    expect(html).toContain("Draft");
  });

  it("offers the override and the comment only on lines that are not published", () => {
    const html = view([line({}), line({ id: "p2", studentId: "s2", status: "PUBLISHED" })]);
    expect(html.match(/data-testid="period-override"/g)).toHaveLength(1);
  });

  it("takes period grades back only for a manager, and only once they are published", () => {
    expect(view([line({ status: "PUBLISHED" })], false)).not.toContain("period-unpublish");
    expect(view([line({ status: "PUBLISHED" })], true)).toContain('data-testid="period-unpublish"');
    expect(view([line({})], true)).not.toContain("period-unpublish");
  });

  it("does not offer to publish before the grades are worked out", () => {
    const html = view([]);
    expect(html).toContain("Not worked out yet");
    expect(html).toMatch(/data-testid="period-publish"[^>]*disabled|disabled[^>]*data-testid="period-publish"/);
  });
});

describe("the results a student or guardian reads", () => {
  const result = (over: Partial<FamilyResult>): FamilyResult => ({
    assessmentId: "a1",
    classId: "c1",
    className: "Grade 4A",
    subjectId: "m",
    subjectName: "Maths",
    title: "Term exam",
    assessmentType: "EXAM",
    absent: false,
    excused: false,
    score: 31.5,
    maxScore: 40,
    gradeLabel: "B+",
    publishedAt: "2026-12-01T10:00:00Z",
    rubricScores: [],
    ...over,
  });
  const period: FamilyPeriodGrade = { academicPeriodId: "t1", classId: "c1", subjectId: "m", subjectName: "Maths", periodName: "Term 1", score: 78.5, gradeLabel: "B", publishedAt: "2026-12-02T10:00:00Z", teacherComment: "Keep going" };
  const seed = (results: FamilyResult[], lines: FamilyPeriodGrade[] = []) => (client: QueryClient) => {
    client.setQueryData(gk.familyResults(SCHOOL.id, "k1"), pages(results));
    client.setQueryData(gk.familyPeriods(SCHOOL.id, "k1"), lines);
    client.setQueryData(gk.familyPeriodResults(SCHOOL.id, "k1"), []);
  };
  const view = (results: FamilyResult[], lines: FamilyPeriodGrade[] = []) => render(<ResultsList schoolId={SCHOOL.id} studentId="k1" />, seed(results, lines));

  it("opens on the subjects when no term is known, one subject at a time, with the mark, the label and the date", () => {
    const html = view([result({}), result({ assessmentId: "a2", title: "Quiz", subjectId: "e", subjectName: "English", score: 9, maxScore: 10, gradeLabel: undefined })]);
    expect(html.match(/data-testid="results-subject"/g)).toHaveLength(1);
    expect(html.match(/data-testid="subject-chip"/g)).toHaveLength(2);
    expect(html).toContain("Maths");
    expect(html).toContain("English");
    expect(html).toContain("31.5 out of 40");
    expect(html).toContain("B+");
    expect(html).toContain("at 2026-12-01T10:00:00Z");
    expect(html).not.toContain('data-testid="term-chip"');
  });

  it("can show another subject, and the latest results of every subject", () => {
    const results = [result({}), result({ assessmentId: "a2", title: "Quiz", subjectId: "e", subjectName: "English", score: 9, maxScore: 10, gradeLabel: undefined, publishedAt: "2026-12-05T10:00:00Z" })];
    const subject = render(<ResultsTabs results={results} lines={[]} overall={[]} defaultTab="subjects" defaultKey="e" />, () => undefined);
    expect(subject).toContain("9 out of 10");
    expect(subject).not.toContain("31.5 out of 40");
    const latest = render(<ResultsTabs results={results} lines={[]} overall={[]} defaultTab="latest" />, () => undefined);
    expect(latest).toContain("31.5 out of 40");
    expect(latest).toContain("9 out of 10");
    expect(latest.indexOf("Quiz")).toBeLessThan(latest.indexOf("Term exam"));
  });

  it("opens on the newest term when a term is published, with the term's result and its subjects, and a chip for each term", () => {
    const t2 = { ...period, academicPeriodId: "t2", periodName: "Term 2", score: 80, publishedAt: "2027-03-02T10:00:00Z" };
    const html = render(
      <ResultsTabs
        results={[result({ academicPeriodId: "t1" }), result({ assessmentId: "a2", academicPeriodId: "t2", title: "Mid exam", publishedAt: "2027-03-01T10:00:00Z" })]}
        lines={[period, t2]}
        overall={[]}
      />,
      () => undefined,
    );
    expect(html.match(/data-testid="term-chip"/g)).toHaveLength(2);
    expect(html).toContain("Mid exam");
    expect(html).toContain("80 percent");
    expect(html).not.toContain("Term exam");
    expect(html).not.toContain("78.5 percent");
  });

  it("says absent and excused in words and never a mark that was not sent", () => {
    const html = view([result({ absent: true, score: undefined }), result({ assessmentId: "a2", excused: true, score: undefined }), result({ assessmentId: "a3", score: undefined })]);
    expect(html).toContain("Absent");
    expect(html).toContain("Excused");
    expect(html).toContain("No mark");
  });

  it("shows the teacher's note and rubric levels as plain text", () => {
    const html = view([result({ feedback: "<b>Good</b> https://example.com", rubricScores: [{ criterionTitle: "Ideas", levelLabel: "Strong", points: 4, comment: "Clear" }] })]);
    expect(html).toContain("&lt;b&gt;Good&lt;/b&gt; https://example.com");
    expect(html).not.toContain('href="https://example.com"');
    expect(html).toContain("Ideas");
    expect(html).toContain("Strong");
  });

  it("shows the published period line of the subject with its comment", () => {
    const html = view([result({})], [period]);
    expect(html).toContain('data-testid="period-result"');
    expect(html).toContain("Term 1");
    expect(html).toContain("78.5 percent");
    expect(html).toContain("Keep going");
  });

  it("shows no average, rank or class figure of its own", () => {
    const html = view([result({}), result({ assessmentId: "a2" })], [period]);
    expect(html.toLowerCase()).not.toMatch(/average|rank|class mean|position/);
  });

  it("says plainly that nothing is published yet", () => {
    expect(view([])).toContain("No results have been published yet.");
  });

  it("asks nothing of a guardian without a child, and a student without a school", () => {
    expect(render(<StudentResults schools={[]} />)).toContain("Results are shown to students of a school.");
    const html = render(<FamilyResults />, (c) => c.setQueryData(familyKeys.children, { children: [], pendingLinks: [] }));
    expect(html).toContain("No child is linked to you with access to results.");
  });
});

describe("the admin screens", () => {
  const scheme = (over: Partial<Scheme>): Scheme => ({
    id: "g1",
    name: "School letters",
    schemeType: "LETTER",
    maxValue: 100,
    defaultScheme: true,
    template: false,
    bands: [{ id: "b1", label: "A", minValue: 80, maxValue: 100, sortOrder: 0 }, { id: "b2", label: "B", minValue: 60, maxValue: 79.99, sortOrder: 1 }],
    ...over,
  });

  it("lists the school's schemes and the country's templates apart, with copy only on a template", () => {
    const html = render(<SchemesView />, (c) => c.setQueryData(gk.schemes(SCHOOL.id), [scheme({}), scheme({ id: "t1", name: "Country letters", template: true, defaultScheme: false })]), ["school.grading.manage"]);
    expect(html.match(/data-testid="scheme-card"/g)).toHaveLength(2);
    expect(html.match(/data-testid="scheme-copy"/g)).toHaveLength(1);
    expect(html).toContain("School letters");
    expect(html).toContain("Default");
    expect(html).toContain('data-testid="scheme-new"');
  });

  it("shows a rubric's criteria and offers edit and delete only on one the caller owns", () => {
    const rubric = (id: string, mine: boolean): Rubric => ({
      id,
      title: `Essay ${id}`,
      inUse: false,
      maxPoints: 8,
      mine,
      ownerId: "u1",
      visibility: "SCHOOL",
      criteria: [{ id: `c-${id}`, title: "Ideas", weight: 2, sortOrder: 0, levels: [{ id: `l1-${id}`, label: "Weak", points: 1, sortOrder: 0 }, { id: `l2-${id}`, label: "Strong", points: 4, sortOrder: 1 }] }],
    });
    const html = render(<RubricsView />, (c) => c.setQueryData(gk.rubrics(SCHOOL.id), [rubric("1", true), rubric("2", false)]));
    expect(html.match(/data-testid="rubric-card"/g)).toHaveLength(2);
    expect(html.match(/Edit/g)).toHaveLength(1);
    expect(html).toContain("Ideas");
    expect(html).toContain("Shared with teachers");
  });
});

describe("the results pill", () => {
  const caps = (over: Partial<Capabilities> = {}): Capabilities => ({ enabled: true, canManage: false, canReadAll: false, guardian: false, student: true, teaches: false, ...over });
  const hrefs = (html: string) => [...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1]);

  it("is not offered to a student before the API has answered, or where grading is off", () => {
    const schools = [{ schoolId: "sch-1", studentId: "stu-1" }];
    expect(hrefs(render(<StudentNav schools={schools} />))).not.toContain("/grades");
    expect(hrefs(render(<StudentNav schools={schools} />, (c) => c.setQueryData(gk.capabilities("sch-1"), caps({ enabled: false }))))).not.toContain("/grades");
  });

  it("is offered once a school says the student reads results", () => {
    const html = render(<StudentNav schools={[{ schoolId: "sch-1", studentId: "stu-1" }]} />, (c) => c.setQueryData(gk.capabilities("sch-1"), caps()));
    expect(hrefs(html)).toContain("/grades");
    expect(html).toContain("Results");
  });

  it("is offered to a guardian only for a school that says so", () => {
    const child = { studentId: "k1", givenName: "A", displayName: "A B", permissions: { canViewAcademics: true }, schools: [{ schoolId: "sch-1", schoolName: "S", schoolSlug: "s", classes: [] }] };
    const seed = (extra?: Capabilities) => (c: QueryClient) => {
      c.setQueryData(familyKeys.children, { children: [child], pendingLinks: [] });
      if (extra) c.setQueryData(gk.capabilities("sch-1"), extra);
    };
    expect(hrefs(render(<FamilyNav />, seed()))).not.toContain("/family/grades");
    expect(hrefs(render(<FamilyNav />, seed(caps({ student: false, guardian: true }))))).toContain("/family/grades");
    expect(hrefs(render(<FamilyNav />, seed(caps({ student: false, guardian: false }))))).not.toContain("/family/grades");
  });
});

