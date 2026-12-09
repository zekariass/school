import { describe, expect, it } from "vitest";
import { byTerm, newestFirst, subjectSections } from "./family";
import type { FamilyPeriodGrade, FamilyPeriodResult, FamilyResult } from "./types";

const result = (over: Partial<FamilyResult>): FamilyResult => ({
  assessmentId: "a1",
  classId: "c1",
  title: "Exam",
  assessmentType: "EXAM",
  absent: false,
  excused: false,
  publishedAt: "2026-12-01T10:00:00Z",
  rubricScores: [],
  ...over,
});
const line = (over: Partial<FamilyPeriodGrade>): FamilyPeriodGrade => ({ academicPeriodId: "t1", classId: "c1", subjectId: "m", publishedAt: "2026-12-02T10:00:00Z", ...over });
const overall = (over: Partial<FamilyPeriodResult>): FamilyPeriodResult => ({ academicPeriodId: "t1", classId: "c1", promotionDecision: "NONE", publishedAt: "2026-12-03T10:00:00Z", ...over });

describe("grouping what a student reads by term", () => {
  it("puts each period's overall result, lines and results together, newest term first, and results of no term last", () => {
    const groups = byTerm(
      [result({ assessmentId: "a1", academicPeriodId: "t1" }), result({ assessmentId: "a2", academicPeriodId: "t2", publishedAt: "2027-03-01T10:00:00Z" }), result({ assessmentId: "a3" })],
      [line({ academicPeriodId: "t1", periodName: "Term 1" })],
      [overall({ academicPeriodId: "t2", periodName: "Term 2", publishedAt: "2027-03-05T10:00:00Z" })],
    );
    expect(groups.map((g) => g.key)).toEqual(["t2", "t1", ""]);
    expect(groups.map((g) => g.name)).toEqual(["Term 2", "Term 1", undefined]);
    expect(groups[0]!.overall).toHaveLength(1);
    expect(groups[1]!.lines).toHaveLength(1);
    expect(groups[1]!.results.map((r) => r.assessmentId)).toEqual(["a1"]);
    expect(groups[2]!.results.map((r) => r.assessmentId)).toEqual(["a3"]);
  });

  it("has no group when nothing is published", () => {
    expect(byTerm([], [], [])).toEqual([]);
  });
});

describe("subject sections", () => {
  it("keeps result order, gives a subject that has only a period line its section, and carries the lines of the subject", () => {
    const sections = subjectSections(
      [result({ assessmentId: "a1", subjectId: "e", subjectName: "English" }), result({ assessmentId: "a2", subjectId: "m", subjectName: "Maths" })],
      [line({ subjectId: "m" }), line({ subjectId: "s", subjectName: "Science" })],
    );
    expect(sections.map((s) => s.key)).toEqual(["e", "m", "s"]);
    expect(sections[1]!.lines).toHaveLength(1);
    expect(sections[2]!.results).toEqual([]);
    expect(sections[2]!.name).toBe("Science");
  });
});

describe("the latest view", () => {
  it("orders by publication, newest first, without touching the input", () => {
    const input = [result({ assessmentId: "old", publishedAt: "2026-01-01T00:00:00Z" }), result({ assessmentId: "new", publishedAt: "2026-06-01T00:00:00Z" })];
    expect(newestFirst(input).map((r) => r.assessmentId)).toEqual(["new", "old"]);
    expect(input.map((r) => r.assessmentId)).toEqual(["old", "new"]);
  });
});
