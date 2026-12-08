import { describe, expect, it } from "vitest";
import { familyDeadline } from "./deadline";
import { extensionBody, extensionForm, extensionProblems } from "./extension";
import { buildUpdateBody, formFromAssignment } from "./form";
import { groupCandidates, groupOf, groupProblems, markBody, parseScore } from "./groups";
import { createOpTracker, isStaleGroupWork, pinDraft } from "./handin";
import { assignmentSettingId } from "./settings";
import type { Assignment, AssignmentGroup } from "./types";

const group = (id: string, name: string, members: string[]): AssignmentGroup =>
  ({ id, name, assignmentId: "a", members: members.map((m) => ({ studentId: m, displayName: m })), handInStatus: "NOT_STARTED", createdAt: "" }) as AssignmentGroup;

describe("the deadline a family sees", () => {
  const a = { myDeadlines: [{ studentId: "one", dueAt: "2027-01-02T00:00:00Z" }] };
  it("is the child's own, or none when the API sent none for that child", () => {
    expect(familyDeadline(a, "one")?.dueAt).toBe("2027-01-02T00:00:00Z");
    expect(familyDeadline(a, "two")).toBeNull();
    expect(familyDeadline({}, "one")).toBeNull();
  });
});

describe("groups", () => {
  const roster = ["a", "b", "c"].map((id) => ({ studentId: id, displayName: id.toUpperCase() }));

  it("offers the addressed students, naming the group of those already in one, and keeps a member who left", () => {
    const groups = [group("g1", "One", ["a", "gone"]), group("g2", "Two", ["b"])];
    const candidates = groupCandidates(roster, { assignedToAll: false, targetStudentIds: ["a", "b"] }, groups, "g1");
    expect(candidates.map((c) => [c.studentId, c.otherGroup])).toEqual([["a", undefined], ["b", "Two"], ["gone", undefined]]);
  });

  it("checks the label and the size", () => {
    expect(groupProblems({ name: " ", memberIds: [] }, 6)).toEqual(["nameRequired"]);
    expect(groupProblems({ name: "x".repeat(41), memberIds: ["a", "b"] }, 1)).toEqual(["nameTooLong", "tooManyMembers"]);
  });

  it("accepts scores of at most two decimals and sends only the own marks that were typed", () => {
    expect(parseScore("12,5")).toBe(12.5);
    for (const bad of ["", "-1", "1.234", "100000", "abc"]) expect(parseScore(bad)).toBeNull();
    const members = group("g", "G", ["a", "b"]).members;
    expect(markBody({ score: "8", own: { a: "9", b: "" } }, members)).toEqual({ score: 8, adjustments: [{ studentId: "a", score: 9 }] });
    expect(markBody({ score: "8", own: { b: "x" } }, members)).toBeNull();
  });

  it("finds the child's group among those sent", () => {
    expect(groupOf([group("g1", "One", ["a"]), group("g2", "Two", ["b"])], "b")?.id).toBe("g2");
    expect(groupOf(undefined, "b")).toBeUndefined();
  });

  it("sends the group id with a hand-in and pins the version of a shared draft", () => {
    const tracker = createOpTracker(() => "op");
    expect(tracker.begin({ assignmentId: "a", studentId: "", text: "t", mediaIds: [], mode: "SUBMIT", groupId: "g1" }).groupId).toBe("g1");
    expect(pinDraft({ id: "s", version: 3, status: "DRAFT" })).toEqual({ id: "s", version: 3 });
    expect(pinDraft({ id: "s", version: 3, status: "SUBMITTED" })).toBeNull();
    expect(isStaleGroupWork("assignments.submission_changed")).toBe(true);
    expect(isStaleGroupWork("assignments.past_due")).toBe(false);
  });
});

describe("individual deadlines", () => {
  it("needs a date and a reason, and sends instants of the school's clock", () => {
    expect(extensionProblems({ dueLocal: "", lateUntilLocal: "", reason: "" }, "UTC", true)).toEqual(["dueRequired", "reasonRequired"]);
    expect(extensionBody({ dueLocal: "2027-01-02T10:00", lateUntilLocal: "2027-01-03T10:00", reason: "ILLNESS" }, { groupId: "g" }, "Africa/Nairobi", false)).toEqual({
      groupId: "g",
      dueAt: "2027-01-02T07:00:00.000Z",
      reasonCode: "ILLNESS",
    });
    expect(extensionForm({ dueAt: "2027-01-02T07:00:00Z", reasonCode: "ABSENCE" }, "Africa/Nairobi")).toEqual({ dueLocal: "2027-01-02T10:00", lateUntilLocal: "", reason: "ABSENCE" });
  });
});

describe("the form and the setting", () => {
  it("sends group work only when it changed", () => {
    const original = { title: "t", assignmentType: "HOMEWORK", submissionTypes: ["TEXT"], files: [], assignedToAll: true, maxAttempts: 1, allowLate: true } as unknown as Assignment;
    const state = formFromAssignment(original, "UTC");
    expect(buildUpdateBody(state, original, "UTC")).toEqual({});
    expect(buildUpdateBody({ ...state, groupWork: true }, original, "UTC")).toEqual({ groupWork: true });
  });

  it("names the group size setting", () => {
    expect(assignmentSettingId("assignments.group.max_size")).toBe("groupMaxSize");
    expect(assignmentSettingId("other")).toBeNull();
  });
});
