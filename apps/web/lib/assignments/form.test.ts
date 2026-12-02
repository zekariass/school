import { describe, expect, it } from "vitest";
import type { Assignment } from "./types";
import { buildCreateBody, buildUpdateBody, formFromAssignment, formProblems, hasChanges, initialForm, submissionFingerprint } from "./form";

const ZONE = "Africa/Nairobi"; // UTC+3, no daylight saving: a fixed offset to check the wall clock against

function filled() {
  return { ...initialForm(), title: "  Fractions  ", instructions: " Do page 4 " };
}

function published(over: Partial<Assignment> = {}): Assignment {
  return {
    id: "a1",
    schoolId: "s",
    classId: "c1",
    assignmentType: "HOMEWORK",
    title: "Fractions",
    instructions: "Do page 4",
    subjectId: "sub1",
    submissionTypes: ["TEXT", "PHOTO"],
    dueAt: "2026-12-10T13:00:00Z",
    allowLate: true,
    maxAttempts: 1,
    assignedToAll: true,
    status: "PUBLISHED",
    createdBy: "u",
    createdAt: "2026-12-01T00:00:00Z",
    files: [],
    acceptingSubmissions: true,
    capabilities: { canEdit: true, canPublish: false, canClose: true, canArchive: true, canDelete: false, canReview: true, canSubmit: false },
    ...over,
  };
}

describe("what is wrong before sending", () => {
  it("needs a title and at least one kind of work", () => {
    expect(formProblems(initialForm(), ZONE, true)).toContain("titleRequired");
    expect(formProblems({ ...filled(), submissionTypes: [] }, ZONE, true)).toContain("typesRequired");
    expect(formProblems(filled(), ZONE, true)).toEqual([]);
  });

  it("checks the dates exist on the school's clock", () => {
    expect(formProblems({ ...filled(), dueLocal: "2026-12-10T16:00" }, ZONE, true)).toEqual([]);
    expect(formProblems({ ...filled(), dueLocal: "2026-02-30T16:00" }, ZONE, true)).toContain("dueInvalid");
    expect(formProblems({ ...filled(), lateUntilLocal: "soon" }, ZONE, true)).toContain("lateUntilInvalid");
  });

  it("keeps attempts between 1 and 10 and asks for students when the audience is chosen ones", () => {
    expect(formProblems({ ...filled(), maxAttempts: "0" }, ZONE, true)).toContain("attemptsInvalid");
    expect(formProblems({ ...filled(), maxAttempts: "11" }, ZONE, true)).toContain("attemptsInvalid");
    expect(formProblems({ ...filled(), maxAttempts: "2.5" }, ZONE, true)).toContain("attemptsInvalid");
    expect(formProblems({ ...filled(), audience: "some" }, ZONE, true)).toContain("studentsRequired");
    expect(formProblems({ ...filled(), audience: "some", studentIds: ["x"] }, ZONE, true)).toEqual([]);
  });

  it("needs a real time to publish later, only when creating", () => {
    expect(formProblems({ ...filled(), publish: "later", publishLocal: "" }, ZONE, true)).toContain("publishInvalid");
    expect(formProblems({ ...filled(), publish: "later", publishLocal: "" }, ZONE, false)).toEqual([]);
  });
});

describe("the create request", () => {
  it("sends a draft with trimmed text and the school's wall clock as instants", () => {
    const body = buildCreateBody({ ...filled(), dueLocal: "2026-12-10T16:00" }, "c1", ZONE);
    expect(body).toMatchObject({ classId: "c1", title: "Fractions", instructions: "Do page 4", mode: "DRAFT", maxAttempts: 1, allowLate: true });
    expect(body.dueAt).toBe("2026-12-10T13:00:00.000Z");
    expect(body.targetStudentIds).toBeUndefined();
    expect(body.publishAt).toBeUndefined();
  });

  it("publishes now, or at a later time on the school's clock", () => {
    expect(buildCreateBody({ ...filled(), publish: "now" }, "c1", ZONE)).toMatchObject({ mode: "PUBLISH" });
    const later = buildCreateBody({ ...filled(), publish: "later", publishLocal: "2026-12-08T08:00" }, "c1", ZONE);
    expect(later).toMatchObject({ mode: "PUBLISH", publishAt: "2026-12-08T05:00:00.000Z" });
  });

  it("names the chosen students and drops the late limit when late work is off", () => {
    const body = buildCreateBody({ ...filled(), audience: "some", studentIds: ["s1", "s2"], allowLate: false, lateUntilLocal: "2026-12-12T10:00" }, "c1", ZONE);
    expect(body.targetStudentIds).toEqual(["s1", "s2"]);
    expect(body.allowLate).toBe(false);
    expect(body.lateUntil).toBeUndefined();
  });

  it("sends the kinds of work in a fixed order", () => {
    expect(buildCreateBody({ ...filled(), submissionTypes: ["FILE", "TEXT"] }, "c1", ZONE).submissionTypes).toEqual(["TEXT", "FILE"]);
  });
});

describe("the edit request", () => {
  it("sends nothing when nothing changed", () => {
    const original = published();
    expect(hasChanges(buildUpdateBody(formFromAssignment(original, ZONE), original, ZONE))).toBe(false);
  });

  it("sends only what changed", () => {
    const original = published();
    const state = { ...formFromAssignment(original, ZONE), title: "Fractions 2", maxAttempts: "3" };
    expect(buildUpdateBody(state, original, ZONE)).toEqual({ title: "Fractions 2", maxAttempts: 3 });
  });

  it("clears a date by its flag", () => {
    const original = published({ lateUntil: "2026-12-12T13:00:00Z" });
    const state = { ...formFromAssignment(original, ZONE), dueLocal: "", lateUntilLocal: "" };
    expect(buildUpdateBody(state, original, ZONE)).toEqual({ clearDueAt: true, clearLateUntil: true });
  });

  it("moves a changed due date to the right instant", () => {
    const original = published();
    const state = { ...formFromAssignment(original, ZONE), dueLocal: "2026-12-11T09:00" };
    expect(buildUpdateBody(state, original, ZONE)).toEqual({ dueAt: "2026-12-11T06:00:00.000Z" });
  });

  it("sends the audience only when it changed", () => {
    const original = published({ assignedToAll: false, targetStudentIds: ["a", "b"] });
    const same = formFromAssignment(original, ZONE);
    expect(buildUpdateBody(same, original, ZONE)).toEqual({});
    expect(buildUpdateBody({ ...same, studentIds: ["a"] }, original, ZONE)).toEqual({ targetStudentIds: ["a"] });
    expect(buildUpdateBody({ ...same, audience: "all" }, original, ZONE)).toEqual({ assignToAll: true });
  });

  it("replaces the files only when the set changed", () => {
    const original = published({ files: [{ mediaId: "m1", kind: "IMAGE", mimeType: "image/png", variants: [] }] });
    const state = formFromAssignment(original, ZONE);
    expect(buildUpdateBody(state, original, ZONE).mediaIds).toBeUndefined();
    expect(buildUpdateBody({ ...state, files: [] }, original, ZONE).mediaIds).toEqual([]);
  });
});

describe("a create's identity", () => {
  it("is the same for the same body and differs for a changed one", () => {
    const a = buildCreateBody(filled(), "c1", ZONE);
    expect(submissionFingerprint(a)).toBe(submissionFingerprint(buildCreateBody(filled(), "c1", ZONE)));
    expect(submissionFingerprint(a)).not.toBe(submissionFingerprint(buildCreateBody({ ...filled(), title: "Other" }, "c1", ZONE)));
  });
});
