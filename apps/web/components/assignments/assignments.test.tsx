import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { ak } from "@/lib/assignments/queries";
import type { Assignment, RosterEntry, StudentAssignmentEntry, Submission } from "@/lib/assignments/types";
import { ClassAssignmentsTab } from "./class-assignments-tab";
import { StatusBadge } from "./badges";
import { TeacherAssignment } from "./teacher-assignment";
import { WorkAssignment } from "./work-assignment";
import { WorkList } from "./work-list";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({ MediaImage: ({ alt }: { alt: string }) => <span data-picture>{alt}</span> }));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/assignments",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "Africa/Nairobi", country: {} as never };
const STUDENT = "stu-1";

function assignment(over: Omit<Partial<Assignment>, "capabilities"> & { capabilities?: Partial<Assignment["capabilities"]> } = {}): Assignment {
  const { capabilities, ...rest } = over;
  return {
    id: "a1",
    schoolId: SCHOOL.id,
    classId: "c1",
    className: "Grade 4A",
    subjectName: "Maths",
    assignmentType: "HOMEWORK",
    title: "Fractions practice",
    instructions: "Do page 4.\nShow your steps.",
    submissionTypes: ["TEXT", "PHOTO"],
    dueAt: "2099-12-10T13:00:00Z",
    allowLate: true,
    maxAttempts: 2,
    assignedToAll: true,
    status: "PUBLISHED",
    createdBy: "u1",
    createdAt: "2026-12-01T08:00:00Z",
    files: [],
    acceptingSubmissions: true,
    myDeadlines: [{ studentId: STUDENT, dueAt: "2099-12-10T13:00:00Z", extended: false, accepting: true }],
    capabilities: { canEdit: false, canPublish: false, canClose: false, canArchive: false, canDelete: false, canReview: false, canSubmit: false, ...capabilities },
    ...rest,
  };
}

function attempt(over: Partial<Submission> = {}): Submission {
  return {
    id: "s1",
    assignmentId: "a1",
    studentId: STUDENT,
    attemptNumber: 1,
    status: "SUBMITTED",
    late: false,
    createdAt: "2026-12-01T09:00:00Z",
    submittedAt: "2026-12-01T10:00:00Z",
    textContent: "One half plus one quarter is three quarters.",
    files: [],
    capabilities: {},
    ...over,
  } as Submission;
}

function render(ui: React.ReactNode, seed: (client: QueryClient) => void = () => undefined) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={[]} isTeacher isStaff={false}>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: null }], pageParams: [undefined] });

describe("the class tab", () => {
  const seed = (client: QueryClient) => client.setQueryData(ak.classList(SCHOOL.id, "c1", "all"), pages([assignment({ status: "DRAFT", title: "Draft one" }), assignment({ id: "a2", title: "Published one", targetStudentIds: ["x", "y"], assignedToAll: false })]));

  it("lists what the API sent with the status in words and links to the workspace page", () => {
    const html = render(<ClassAssignmentsTab classId="c1" subjectIds={[]} membership={{ myMembership: "TEACHER", myTeacherRole: "LEAD" }} />, seed);
    expect(html.match(/data-testid="assignment-card"/g)).toHaveLength(2);
    expect(html).toContain("Draft one");
    expect(html).toContain("Draft");
    expect(html).toContain('href="/s/sunrise/assignments/a2"');
    expect(html).toContain("2 students");
    expect(html).toContain("Whole class");
  });

  it("offers a new assignment to the teachers who set work, and not to an assistant", () => {
    expect(render(<ClassAssignmentsTab classId="c1" subjectIds={[]} membership={{ myMembership: "TEACHER", myTeacherRole: "LEAD" }} />, seed)).toContain('data-testid="assignment-new"');
    expect(render(<ClassAssignmentsTab classId="c1" subjectIds={[]} membership={{ myMembership: "TEACHER", myTeacherRole: "ASSISTANT" }} />, seed)).not.toContain('data-testid="assignment-new"');
  });

  it("says what to do next on an empty list", () => {
    const html = render(<ClassAssignmentsTab classId="c1" subjectIds={[]} membership={{ myMembership: "TEACHER", myTeacherRole: "CO_TEACHER" }} />, (c) => c.setQueryData(ak.classList(SCHOOL.id, "c1", "all"), pages([])));
    expect(html).toContain("No assignments yet");
    expect(html).toContain('role="status"');
  });
});

describe("the teacher's page", () => {
  const roster: RosterEntry[] = [
    { studentId: "s-a", displayName: "Amina", state: "SUBMITTED", attempts: 1, latest: attempt({ capabilities: { canReview: true, canMark: false } }) },
    { studentId: "s-b", displayName: "Bekele", state: "NOT_STARTED", attempts: 0 },
    { studentId: "s-c", displayName: "Chaltu", state: "MISSING", attempts: 1, latest: attempt({ id: "s3", status: "MISSING" }) },
  ];
  const page = (a: Assignment) => (client: QueryClient) => {
    client.setQueryData(ak.one(SCHOOL.id, a.id), a);
    client.setQueryData(ak.roster(SCHOOL.id, a.id), pages(roster));
    client.setQueryData(ak.objectives(SCHOOL.id, a.id), []);
  };

  it("shows the buttons the capabilities allow and no others", () => {
    const a = assignment({ capabilities: { canEdit: true, canClose: true, canArchive: true, canReview: true } });
    const html = render(<TeacherAssignment assignmentId="a1" />, page(a));
    for (const id of ["assignment-edit", "assignment-close", "assignment-archive"]) expect(html).toContain(`data-testid="${id}"`);
    for (const id of ["assignment-publish", "assignment-delete", "assignment-reopen"]) expect(html).not.toContain(`data-testid="${id}"`);
  });

  it("offers publish and delete on a draft", () => {
    const a = assignment({ status: "DRAFT", capabilities: { canEdit: true, canPublish: true, canDelete: true } });
    const html = render(<TeacherAssignment assignmentId="a1" />, page(a));
    expect(html).toContain('data-testid="assignment-publish"');
    expect(html).toContain('data-testid="assignment-delete"');
    expect(html).not.toContain("assignment-roster");
  });

  it("shows the roster to a reviewing teacher with the summary and the right row buttons", () => {
    const html = render(<TeacherAssignment assignmentId="a1" />, page(assignment({ capabilities: { canReview: true } })));
    expect(html.match(/data-testid="assignment-roster-row"/g)).toHaveLength(3);
    expect(html).toContain("Amina");
    expect(html.match(/data-testid="summary-total">3</)).toBeTruthy();
    expect(html.match(/data-testid="summary-to-review">1</)).toBeTruthy();
    expect(html.match(/data-testid="summary-not-started">1</)).toBeTruthy();
    // review only the handed-in one; mark the one who has not started; take back the missing one
    expect(html.match(/data-testid="assignment-review-open"/g)).toHaveLength(1);
    expect(html.match(/data-testid="assignment-mark-missing"/g)).toHaveLength(1);
    expect(html.match(/data-testid="assignment-unmark"/g)).toHaveLength(1);
  });

  it("renders the instructions as plain text, not as markup or links", () => {
    const html = render(<TeacherAssignment assignmentId="a1" />, page(assignment({ instructions: "<b>Read</b> https://example.com", capabilities: { canReview: true } })));
    expect(html).toContain("&lt;b&gt;Read&lt;/b&gt; https://example.com");
    expect(html).not.toContain('href="https://example.com"');
  });
});

describe("a student's list", () => {
  const entry = (id: string, latest?: Submission): StudentAssignmentEntry => ({ assignment: assignment({ id, title: `Work ${id}` }), latest, attempts: latest ? 1 : 0, canStartAttempt: !latest });
  const seed = (client: QueryClient) =>
    client.setQueryData(
      ak.studentList(SCHOOL.id, STUDENT),
      pages([entry("t1"), entry("t2", attempt({ status: "RESUBMIT_REQUESTED" })), entry("w1", attempt()), entry("d1", attempt({ status: "RETURNED", feedback: "Well done" }))]),
    );

  it("starts on what is to do, with a count per group", () => {
    const html = render(<WorkList schoolId={SCHOOL.id} studentId={STUDENT} hrefFor={(a) => `/assignments/${a.schoolId}/${a.id}`} />, seed);
    expect(html.match(/data-testid="work-card"/g)).toHaveLength(2);
    expect(html).toContain("To do (2)");
    expect(html).toContain("Handed in (1)");
    expect(html).toContain("Done (1)");
    expect(html).toContain('href="/assignments/sch-1/t2"');
    expect(html).toContain("Changes asked for");
    expect(html).not.toContain("Work d1");
  });

  it("says so in words when nothing is to do", () => {
    const html = render(<WorkList schoolId={SCHOOL.id} studentId={STUDENT} hrefFor={() => "/x"} />, (c) => c.setQueryData(ak.studentList(SCHOOL.id, STUDENT), pages([entry("d1", attempt({ status: "RETURNED" }))])));
    expect(html).toContain("Nothing to do right now.");
  });
});

describe("a student's assignment", () => {
  const seed = (a: Assignment, attempts: Submission[]) => (client: QueryClient) => {
    client.setQueryData(ak.one(SCHOOL.id, a.id), a);
    client.setQueryData(ak.attempts(SCHOOL.id, a.id, STUDENT), attempts);
  };
  const view = (a: Assignment, attempts: Submission[], forChild = false) =>
    render(<WorkAssignment schoolId={SCHOOL.id} assignmentId={a.id} studentId={STUDENT} forChild={forChild} backHref="/assignments" backLabel="Back to my work" />, seed(a, attempts));

  it("offers the hand-in when the API says the person may submit and nothing is open", () => {
    const html = view(assignment({ capabilities: { canSubmit: true } }), []);
    expect(html).toContain('data-testid="assignment-handin"');
    expect(html).toContain('data-testid="assignment-text"');
    expect(html).toContain('data-testid="assignment-handin-files"');
    expect(html).toContain("Your work");
  });

  it("says that the late-work line is about late work, not about this student's work", () => {
    expect(view(assignment(), [])).toContain("Late work: Accepted, marked late");
    expect(view(assignment({ allowLate: false }), [])).toContain("Late work: Not accepted");
  });

  it("offers no hand-in when the API does not", () => {
    const html = view(assignment({ capabilities: { canSubmit: false } }), []);
    expect(html).not.toContain('data-testid="assignment-handin"');
    expect(html).toContain("Nothing has been handed in yet.");
  });

  it("keeps a text-only assignment free of the file field", () => {
    expect(view(assignment({ submissionTypes: ["TEXT"], capabilities: { canSubmit: true } }), [])).not.toContain("assignment-handin-files");
    expect(view(assignment({ submissionTypes: ["PHOTO"], capabilities: { canSubmit: true } }), [])).not.toContain('data-testid="assignment-text"');
  });

  it("continues an open draft the attempt says may be edited, starting from its words", () => {
    const html = view(assignment({ capabilities: { canSubmit: true } }), [attempt({ status: "DRAFT", textContent: "half done", capabilities: { canEdit: true, canSubmit: true } })]);
    expect(html).toContain("Continue your work");
    expect(html).toContain("half done");
  });

  it("shows the teacher's feedback, what was handed in and that a resubmission was asked for", () => {
    const html = view(assignment({ capabilities: { canSubmit: true } }), [attempt({ status: "RESUBMIT_REQUESTED", feedback: "Show the working." })]);
    expect(html).toContain('data-testid="work-feedback"');
    expect(html).toContain("Show the working.");
    expect(html).toContain("Your teacher asked for another try.");
    expect(html).toContain('data-testid="work-attempt"');
    // a new attempt may be started after the request
    expect(html).toContain('data-testid="assignment-handin"');
  });

  it("marks late work and work a parent handed in, and offers nothing more after a return", () => {
    const html = view(assignment({ capabilities: { canSubmit: true } }), [attempt({ status: "RETURNED", late: true, submittedByRole: "GUARDIAN", feedback: "Good" })]);
    expect(html).toContain("Late");
    expect(html).toContain("Handed in by a parent");
    expect(html).not.toContain('data-testid="assignment-handin"');
  });

  it("titles the hand-in of a guardian for the child", () => {
    expect(view(assignment({ capabilities: { canSubmit: true } }), [], true)).toContain("Hand in for your child");
  });

  it("lists the pictures a student handed in without opening any link", () => {
    const html = view(assignment(), [attempt({ files: [{ mediaId: "m1", kind: "IMAGE", mimeType: "image/png", variants: ["THUMB"], sortOrder: 0 }] as never })]);
    expect(html).toContain('data-testid="assignment-picture"');
    expect(html).not.toMatch(/(?:href|src)="https?:/);
  });
});

describe("badges", () => {
  it("name every status in words", () => {
    for (const status of ["DRAFT", "SCHEDULED", "PUBLISHED", "CLOSED", "ARCHIVED"] as const) {
      const html = render(<StatusBadge status={status} />);
      expect(html).toContain(`data-status="${status}"`);
      expect(html).toContain(messages.en.school.assignments.status[status]);
    }
  });
});

describe("group work and individual deadlines", () => {
  const group = {
    id: "g1",
    assignmentId: "a1",
    name: "Team 1",
    members: [{ studentId: STUDENT, displayName: "Amina" }, { studentId: "s-b", displayName: "Bekele" }],
    memberCount: 2,
    handInStatus: "SUBMITTED",
    createdAt: "2026-12-01T08:00:00Z",
  };
  const work = (a: Assignment, attempts: Submission[], groups: unknown[], forChild = false) =>
    render(<WorkAssignment schoolId={SCHOOL.id} assignmentId={a.id} studentId={STUDENT} forChild={forChild} backHref="/assignments" backLabel="Back" />, (client) => {
      client.setQueryData(ak.one(SCHOOL.id, a.id), a);
      client.setQueryData(ak.attempts(SCHOOL.id, a.id, STUDENT), attempts);
      client.setQueryData(ak.groups(SCHOOL.id, a.id), groups);
    });

  it("shows a family the child's own deadline, never the assignment's", () => {
    const a = assignment({ myDeadlines: [{ studentId: STUDENT, dueAt: "2099-12-20T13:00:00Z", extended: true, accepting: true }] });
    const html = work(a, [], []);
    expect(html).toContain("at 2099-12-20T13:00:00Z");
    expect(html).not.toContain("at 2099-12-10T13:00:00Z");
    expect(html).toContain("You have more time");
  });

  it("shows a student their group, its members and who did what", () => {
    const handed = attempt({
      studentId: undefined,
      groupId: "g1",
      contributions: [{ studentId: "s-b", displayName: "Bekele", action: "SUBMIT", version: 2, at: "2026-12-01T10:00:00Z", onBehalf: false }],
    });
    const html = work(assignment({ groupWork: true }), [handed], [group]);
    expect(html).toContain("Group: Team 1");
    expect(html).toContain("Amina, Bekele");
    expect(html).toContain("Bekele handed it in");
  });

  it("shows a guardian only the state of a group's work", () => {
    const state = attempt({ studentId: undefined, groupId: "g1", textContent: undefined, files: [] });
    const html = work(assignment({ groupWork: true }), [state], [{ ...group, members: [group.members[0]], memberCount: 1 }], true);
    expect(html).toContain('data-testid="work-attempt"');
    expect(html).toContain("shown only to the group");
    expect(html).not.toContain('data-testid="assignment-handin"');
    expect(html).not.toContain("assignment-contributions");
  });

  it("gives a reviewing teacher the groups instead of a per-student roster, with one review per group", () => {
    const a = assignment({ groupWork: true, groupMaxSize: 6, capabilities: { canEdit: true, canReview: true } });
    const latest = attempt({ studentId: undefined, groupId: "g1", capabilities: { canReview: true, canMark: false } });
    const html = render(<TeacherAssignment assignmentId="a1" />, (client) => {
      client.setQueryData(ak.one(SCHOOL.id, a.id), a);
      client.setQueryData(ak.objectives(SCHOOL.id, a.id), []);
      client.setQueryData(ak.groups(SCHOOL.id, a.id), [group]);
      client.setQueryData(ak.roster(SCHOOL.id, a.id), pages([{ studentId: STUDENT, displayName: "Amina", state: "SUBMITTED", attempts: 1, groupId: "g1", latest }]));
      client.setQueryData(ak.extensions(SCHOOL.id, a.id), pages([]));
    });
    expect(html).toContain('data-testid="group-card"');
    expect(html).toContain('data-testid="group-review"');
    expect(html).toContain('data-testid="group-mark-open"');
    expect(html).toContain('data-testid="assignment-extensions"');
    expect(html).not.toContain('data-testid="assignment-roster-row"');
  });

  it("offers no extension where the assignment has no deadline or may not be changed", () => {
    for (const a of [assignment({ dueAt: undefined, capabilities: { canEdit: true } }), assignment({ capabilities: { canReview: true } })]) {
      const html = render(<TeacherAssignment assignmentId="a1" />, (client) => {
        client.setQueryData(ak.one(SCHOOL.id, a.id), a);
        client.setQueryData(ak.objectives(SCHOOL.id, a.id), []);
        client.setQueryData(ak.roster(SCHOOL.id, a.id), pages([]));
      });
      expect(html).not.toContain('data-testid="assignment-extensions"');
    }
  });
});
