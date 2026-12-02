import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import type { Assignment, RosterEntry, StudentAssignmentEntry, Submission } from "./types";
import {
  acceptsFiles,
  acceptsText,
  assignmentActions,
  attemptStateKey,
  documentFiles,
  dueState,
  editableDraft,
  imageFiles,
  inGroup,
  isFeatureOff,
  isNothingHere,
  latestFeedback,
  localizedText,
  mayStartAttempt,
  mergeRoster,
  offersNewAssignment,
  rosterActions,
  submissionMimeTypes,
  summarizeRoster,
  workGroup,
} from "./view";

function submission(over: Partial<Submission>): Submission {
  return {
    id: "s1",
    assignmentId: "a1",
    studentId: "st1",
    attemptNumber: 1,
    status: "SUBMITTED",
    late: false,
    createdAt: "2026-12-01T08:00:00Z",
    files: [],
    capabilities: {},
    ...over,
  } as Submission;
}

function assignment(over: Omit<Partial<Assignment>, "capabilities"> & { capabilities?: Partial<Assignment["capabilities"]> } = {}): Assignment {
  const { capabilities, ...rest } = over;
  return {
    id: "a1",
    schoolId: "sch",
    classId: "c1",
    assignmentType: "HOMEWORK",
    title: "Fractions",
    submissionTypes: ["TEXT"],
    allowLate: true,
    maxAttempts: 1,
    assignedToAll: true,
    status: "PUBLISHED",
    createdBy: "u1",
    createdAt: "2026-12-01T08:00:00Z",
    files: [],
    acceptingSubmissions: true,
    capabilities: { canEdit: false, canPublish: false, canClose: false, canArchive: false, canDelete: false, canReview: false, canSubmit: false, ...capabilities },
    ...rest,
  };
}

const entry = (latest?: Submission): StudentAssignmentEntry => ({ assignment: assignment(), latest, attempts: latest ? 1 : 0, canStartAttempt: !latest });

describe("the file types of a hand-in", () => {
  it("lets photos be images and files be PDFs, and text carry none", () => {
    expect(submissionMimeTypes(["TEXT"])).toEqual([]);
    expect(submissionMimeTypes(["PHOTO"])).toEqual(["image/jpeg", "image/png", "image/webp"]);
    expect(submissionMimeTypes(["FILE"])).toEqual(["application/pdf"]);
    expect(submissionMimeTypes(["PHOTO", "FILE"])).toContain("application/pdf");
  });

  it("says what an assignment asks for", () => {
    expect(acceptsText(["TEXT"])).toBe(true);
    expect(acceptsFiles(["TEXT"])).toBe(false);
    expect(acceptsFiles(["FILE"])).toBe(true);
  });

  it("splits pictures from documents", () => {
    const files = [
      { mediaId: "1", kind: "IMAGE" },
      { mediaId: "2", kind: "DOCUMENT" },
    ] as never;
    expect(imageFiles(files)).toHaveLength(1);
    expect(documentFiles(files)).toHaveLength(1);
  });
});

describe("a student's groups", () => {
  it("sorts by the latest attempt: nothing, a draft or a request for changes is to do", () => {
    expect(workGroup(entry())).toBe("todo");
    expect(workGroup(entry(submission({ status: "DRAFT" })))).toBe("todo");
    expect(workGroup(entry(submission({ status: "RESUBMIT_REQUESTED" })))).toBe("todo");
  });

  it("puts a handed-in attempt with the teacher and settled ones in done", () => {
    expect(workGroup(entry(submission({ status: "SUBMITTED" })))).toBe("waiting");
    for (const status of ["RETURNED", "EXCUSED", "MISSING"] as const) expect(workGroup(entry(submission({ status })))).toBe("done");
  });

  it("filters a list by group", () => {
    const all = [entry(), entry(submission({ status: "SUBMITTED" })), entry(submission({ status: "RETURNED" }))];
    expect(inGroup(all, "todo")).toHaveLength(1);
    expect(inGroup(all, "waiting")).toHaveLength(1);
    expect(inGroup(all, "done")).toHaveLength(1);
  });

  it("names the state key of the latest attempt", () => {
    expect(attemptStateKey(undefined)).toBe("notStarted");
    expect(attemptStateKey(submission({ status: "RETURNED" }))).toBe("RETURNED");
  });
});

describe("the deadline badge", () => {
  const now = new Date("2026-12-02T10:00:00Z");
  it("is overdue after the deadline, soon within a day, later otherwise", () => {
    expect(dueState("2026-12-02T09:00:00Z", now)).toBe("overdue");
    expect(dueState("2026-12-03T09:00:00Z", now)).toBe("soon");
    expect(dueState("2026-12-10T09:00:00Z", now)).toBe("later");
  });

  it("is none without a deadline or with a broken one", () => {
    expect(dueState(undefined, now)).toBe("none");
    expect(dueState("nonsense", now)).toBe("none");
  });
});

describe("the attempts page", () => {
  it("offers an open draft only when the attempt says it may be edited", () => {
    expect(editableDraft([submission({ status: "DRAFT", capabilities: { canEdit: true } })])?.status).toBe("DRAFT");
    expect(editableDraft([submission({ status: "DRAFT", capabilities: { canEdit: false } })])).toBeUndefined();
    expect(editableDraft([submission({ status: "SUBMITTED", capabilities: { canEdit: true } })])).toBeUndefined();
  });

  it("offers a new attempt when the API says the person may submit and nothing is open, handed in or settled", () => {
    const ok = assignment({ capabilities: { canSubmit: true } });
    expect(mayStartAttempt(ok, [])).toBe(true);
    expect(mayStartAttempt(ok, [submission({ status: "RESUBMIT_REQUESTED" })])).toBe(true);
    for (const status of ["DRAFT", "SUBMITTED", "RETURNED", "EXCUSED", "MISSING"] as const) expect(mayStartAttempt(ok, [submission({ status })])).toBe(false);
    expect(mayStartAttempt(assignment({ capabilities: { canSubmit: false } }), [])).toBe(false);
  });

  it("finds the newest feedback", () => {
    const attempts = [submission({ id: "1", feedback: "first" }), submission({ id: "2" }), submission({ id: "3", feedback: "third" }), submission({ id: "4" })];
    expect(latestFeedback(attempts)?.id).toBe("3");
    expect(latestFeedback([submission({})])).toBeUndefined();
  });
});

describe("the teacher's roster", () => {
  const row = (state: string, latest?: Partial<Submission>): RosterEntry => ({ studentId: state + (latest?.id ?? ""), state, attempts: 1, latest: latest ? submission(latest) : undefined }) as RosterEntry;

  it("counts who handed in and who waits for review", () => {
    const summary = summarizeRoster([row("NOT_STARTED"), row("SUBMITTED"), row("SUBMITTED"), row("RETURNED"), row("RESUBMIT_REQUESTED"), row("EXCUSED"), row("MISSING")]);
    expect(summary).toEqual({ total: 7, handedIn: 4, toReview: 2, returned: 1, notStarted: 1, excusedOrMissing: 2, resubmit: 1 });
  });

  it("merges pages with each student once", () => {
    const a = { studentId: "1", state: "SUBMITTED", attempts: 1 } as RosterEntry;
    const b = { studentId: "2", state: "NOT_STARTED", attempts: 0 } as RosterEntry;
    expect(mergeRoster([{ items: [a, b] }, { items: [a] }]).map((e) => e.studentId)).toEqual(["1", "2"]);
    expect(mergeRoster(undefined)).toEqual([]);
  });

  it("reviews only an attempt the API lets this teacher review", () => {
    expect(rosterActions(row("SUBMITTED", { capabilities: { canReview: true } })).review).toBe(true);
    expect(rosterActions(row("SUBMITTED", { capabilities: { canReview: false } })).review).toBe(false);
    expect(rosterActions(row("RETURNED", { capabilities: { canReview: true } })).review).toBe(false);
  });

  it("marks a student who has not started and takes a mark back", () => {
    expect(rosterActions(row("NOT_STARTED")).mark).toBe(true);
    expect(rosterActions(row("MISSING", { status: "MISSING" })).unmark).toBe(true);
    expect(rosterActions(row("MISSING", { status: "MISSING" })).mark).toBe(false);
    expect(rosterActions(row("NOT_STARTED")).unmark).toBe(false);
  });
});

describe("the assignment's controls", () => {
  it("follow the capabilities the API sent", () => {
    const none = assignmentActions(assignment());
    expect(Object.values(none).every((v) => v === false)).toBe(true);
    const draft = assignmentActions(assignment({ status: "DRAFT", capabilities: { canEdit: true, canPublish: true, canDelete: true } }));
    expect(draft).toMatchObject({ edit: true, publish: true, remove: true, close: false, archive: false });
  });

  it("offers reopen on a closed assignment to whoever may archive it", () => {
    expect(assignmentActions(assignment({ status: "CLOSED", capabilities: { canArchive: true } })).reopen).toBe(true);
    expect(assignmentActions(assignment({ status: "PUBLISHED", capabilities: { canArchive: true } })).reopen).toBe(false);
    expect(assignmentActions(assignment({ status: "CLOSED", capabilities: { canArchive: false } })).reopen).toBe(false);
  });

  it("offers a new assignment to the teachers who set work", () => {
    expect(offersNewAssignment({ myMembership: "TEACHER", myTeacherRole: "LEAD" })).toBe(true);
    expect(offersNewAssignment({ myMembership: "TEACHER", myTeacherRole: "SUBJECT_TEACHER" })).toBe(true);
    expect(offersNewAssignment({ myMembership: "TEACHER", myTeacherRole: "ASSISTANT" })).toBe(false);
    expect(offersNewAssignment({ myMembership: "STUDENT" })).toBe(false);
    expect(offersNewAssignment({})).toBe(false);
  });
});

describe("text and problems", () => {
  it("shows a description in the viewer's language, else English, else the first", () => {
    expect(localizedText({ en: "Add", am: "ደምር" }, "am")).toBe("ደምር");
    expect(localizedText({ en: "Add" }, "am")).toBe("Add");
    expect(localizedText({ fr: "Ajouter" }, "am")).toBe("Ajouter");
    expect(localizedText(undefined, "en")).toBe("");
  });

  it("recognizes the school having assignments off, and a 404", () => {
    const off = new ApiRequestError(403, { code: "assignments.feature_disabled", status: 403, title: "x" } as never);
    expect(isFeatureOff(off)).toBe(true);
    expect(isFeatureOff(new ApiRequestError(403, { code: "assignments.not_allowed", status: 403, title: "x" } as never))).toBe(false);
    expect(isFeatureOff(new Error("x"))).toBe(false);
    expect(isNothingHere(new ApiRequestError(404))).toBe(true);
    expect(isNothingHere(off)).toBe(false);
  });
});
