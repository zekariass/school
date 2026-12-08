import { describe, expect, it } from "vitest";
import type { Assessment, GradingResult } from "@/lib/grading/types";
import { addressedStudents, groupMarkBody, linkBody, linkCandidates, linkForm, linkProblems, scoreEntries } from "./gradebook";

const assessment = (over: Partial<Assessment> = {}): Assessment => ({
  id: "as-1",
  classId: "c1",
  subjectId: "maths",
  academicPeriodId: "p1",
  assessmentType: "ASSIGNMENT",
  title: "Fractions",
  maxScore: 10,
  weight: 1,
  status: "DRAFT",
  counts: { students: 2, marked: 0, absent: 0, excused: 0 },
  version: 0,
  ...over,
});

const result = (studentId: string, over: Partial<GradingResult> = {}): GradingResult =>
  ({ assessmentId: "as-1", studentId, absent: false, excused: false, score: 7, status: "DRAFT", version: 3, rubricScores: [], ...over }) as GradingResult;

describe("how an assignment is made to count", () => {
  it("starts from the assignment's subject and term and needs a maximum", () => {
    const state = linkForm({ subjectId: "maths", academicPeriodId: "p1" });
    expect(linkProblems(state)).toEqual(["maxRequired"]);
    expect(linkBody({ ...state, maxScore: "20", weight: "2,5" })).toEqual({ subjectId: "maths", academicPeriodId: "p1", maxScore: 20, weight: 2.5 });
    expect(linkProblems({ ...state, maxScore: "0", weight: "101" })).toEqual(["maxInvalid", "weightInvalid"]);
  });

  it("sends only the assessment when an existing one is taken", () => {
    const state = { ...linkForm({ subjectId: "maths" }), assessmentId: "as-9", maxScore: "5" };
    expect(linkProblems(state)).toEqual([]);
    expect(linkBody(state)).toEqual({ assessmentId: "as-9" });
  });

  it("sends only what changed on the linked one", () => {
    const current = assessment();
    const state = linkForm({}, current);
    expect(linkBody(state, current)).toEqual({});
    expect(linkBody({ ...state, weight: "3" }, current)).toEqual({ weight: 3 });
  });

  it("offers only unpublished assessments that can take marks", () => {
    const list = [
      assessment({ id: "ok", assessmentType: "EXAM" }),
      assessment({ id: "published", status: "PUBLISHED" }),
      assessment({ id: "quiz", assessmentType: "QUIZ" }),
      assessment({ id: "taken", assignmentId: "a2" }),
      assessment({ id: "rubric", rubricId: "r1" }),
      assessment({ id: "english", subjectId: "english" }),
    ];
    expect(linkCandidates(list, "maths").map((a) => a.id)).toEqual(["ok"]);
  });
});

describe("score entry", () => {
  it("lists the addressed students", () => {
    const students = [
      { studentId: "s1", displayName: "A" },
      { studentId: "s2", displayName: "B" },
    ];
    expect(addressedStudents(students, { assignedToAll: true })).toHaveLength(2);
    expect(addressedStudents(students, { assignedToAll: false, targetStudentIds: ["s2"] }).map((s) => s.studentId)).toEqual(["s2"]);
  });

  it("sends only changed cells, with the version seen, and names what cannot be read", () => {
    const { entries, invalid } = scoreEntries({ s1: "7", s2: "8", s3: "A", s4: "x" }, [result("s1"), result("s2")]);
    expect(entries).toEqual([
      { studentId: "s2", expectedVersion: 3, score: 8 },
      { studentId: "s3", absent: true },
    ]);
    expect(invalid).toEqual(["s4"]);
  });

  it("builds a group mark with the members whose score differs", () => {
    const members = [{ studentId: "s1" }, { studentId: "s2" }];
    expect(groupMarkBody({ score: "7", adjustments: { s2: "9", s1: " " } }, members)).toEqual({ score: 7, adjustments: [{ studentId: "s2", score: 9 }] });
    expect(groupMarkBody({ score: "seven", adjustments: {} }, members)).toBeNull();
    expect(groupMarkBody({ score: "7", adjustments: { s1: "-1" } }, members)).toBeNull();
  });
});
