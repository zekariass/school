import { describe, expect, it } from "vitest";
import { buildCreateBody, buildUpdateBody, formFromAssessment, formProblems, hasChanges, initialForm, parseDecimal, submissionFingerprint } from "./form";
import { bySubject, mergeResults, periodLinesOf, resultKind } from "./family";
import { isOverridden, parseOverride, periodRows, periodState } from "./period";
import { rubricComplete, rubricPreview } from "./rubric-scoring";
import {
  emptyCriterion,
  initialRubric,
  initialScheme,
  moveItem,
  rubricBody,
  rubricFormFrom,
  rubricMaxPoints,
  rubricProblems,
  schemeBody,
  schemeFormFrom,
  schemeProblems,
  splitSchemes,
} from "./scheme";
import { isFeatureOff, isNothingHere, progressOf, tabAvailable, writableColumns } from "./view";
import { ApiRequestError } from "@/lib/api-error";
import type { Assessment, FamilyResult, PeriodGrade, Rubric, Scheme } from "./types";

function assessment(over: Partial<Assessment> = {}): Assessment {
  return {
    id: "a1",
    classId: "c1",
    title: "Term exam",
    assessmentType: "EXAM",
    status: "DRAFT",
    version: 1,
    maxScore: 40,
    weight: 30,
    counts: { students: 28, marked: 0, absent: 0, excused: 0 },
    ...over,
  };
}

describe("the assessment form", () => {
  it("needs a title and, without a rubric, a maximum above zero", () => {
    expect(formProblems(initialForm())).toEqual(["titleRequired", "maxRequired"]);
    expect(formProblems({ ...initialForm(), title: "Exam", maxScore: "0" })).toEqual(["maxInvalid"]);
    expect(formProblems({ ...initialForm(), title: "Exam", maxScore: "40" })).toEqual([]);
    expect(formProblems({ ...initialForm(), title: "Exam", maxScore: "40,5", weight: "x" })).toEqual(["weightInvalid"]);
    expect(formProblems({ ...initialForm(), title: "x".repeat(201), maxScore: "40" })).toEqual(["titleTooLong"]);
  });

  it("takes the maximum from the rubric when one is chosen", () => {
    const state = { ...initialForm(), title: "Project", rubricId: "r1" };
    expect(formProblems(state)).toEqual([]);
    expect(buildCreateBody({ ...state, maxScore: "99" })).toEqual({ title: "Project", assessmentType: "EXAM", rubricId: "r1" });
  });

  it("sends only what was chosen, with comma decimals understood", () => {
    expect(
      buildCreateBody({ ...initialForm(), title: " Exam ", assessmentType: "PROJECT", subjectId: "s1", academicPeriodId: "p1", assessedOn: "2026-12-01", maxScore: "40", weight: "12,5", gradingSchemeId: "g1" }),
    ).toEqual({ title: "Exam", assessmentType: "PROJECT", subjectId: "s1", academicPeriodId: "p1", assessedOn: "2026-12-01", gradingSchemeId: "g1", maxScore: 40, weight: 12.5 });
    expect(buildCreateBody({ ...initialForm(), title: "Exam", maxScore: "40" })).toEqual({ title: "Exam", assessmentType: "EXAM", maxScore: 40 });
    expect(parseDecimal("1.234")).toBeNull();
    expect(parseDecimal("-1")).toBeNull();
  });

  it("sends only the changed fields of an edit, and leaves the maximum alone once marks are in", () => {
    const current = assessment({ academicPeriodId: "p1" });
    const state = formFromAssessment(current);
    expect(hasChanges(buildUpdateBody(state, current))).toBe(false);
    expect(buildUpdateBody({ ...state, title: "Final exam", maxScore: "50", weight: "20" }, current)).toEqual({ title: "Final exam", maxScore: 50, weight: 20 });
    const marked = assessment({ counts: { students: 28, marked: 3, absent: 0, excused: 0 } });
    expect(buildUpdateBody({ ...formFromAssessment(marked), maxScore: "50", title: "Final exam" }, marked)).toEqual({ title: "Final exam" });
  });

  it("keeps one fingerprint for the same body (the same retry keeps its Idempotency-Key)", () => {
    const a = buildCreateBody({ ...initialForm(), title: "Exam", maxScore: "40" });
    expect(submissionFingerprint(a)).toBe(submissionFingerprint({ ...a }));
    expect(submissionFingerprint(a)).not.toBe(submissionFingerprint({ ...a, maxScore: 41 }));
  });
});

describe("schemes", () => {
  it("checks the shape of the bands and leaves overlaps to the API", () => {
    expect(schemeProblems(initialScheme())).toEqual(["nameRequired", "bandLabel", "bandRange"]);
    const ok = { ...initialScheme(), name: "Letters", bands: [{ label: "A", minValue: "90", maxValue: "100", gpaValue: "4" }, { label: "B", minValue: "80", maxValue: "89,99", gpaValue: "" }] };
    expect(schemeProblems(ok)).toEqual([]);
    expect(schemeProblems({ ...ok, bands: [{ label: "A", minValue: "90", maxValue: "120", gpaValue: "" }] })).toEqual(["bandRange"]);
    expect(schemeProblems({ ...ok, bands: [{ label: "A", minValue: "95", maxValue: "90", gpaValue: "" }] })).toEqual(["bandRange"]);
    expect(schemeProblems({ ...ok, maxValue: "0" })).toContain("maxInvalid");
  });

  it("builds the request and reads a scheme back lowest band first", () => {
    const body = schemeBody({ name: " Letters ", schemeType: "LETTER", maxValue: "100", makeDefault: true, bands: [{ label: "A", minValue: "90", maxValue: "100", gpaValue: "4" }, { label: "B", minValue: "80", maxValue: "89.99", gpaValue: "" }], roundingPlaces: "1", roundingMode: "FLOOR" });
    expect(body).toEqual({
      roundingPlaces: 1,
      roundingMode: "FLOOR",
      name: "Letters",
      schemeType: "LETTER",
      maxValue: 100,
      makeDefault: true,
      bands: [
        { label: "A", minValue: 90, maxValue: 100, gpaValue: 4 },
        { label: "B", minValue: 80, maxValue: 89.99 },
      ],
    });
    const scheme: Scheme = { id: "g1", name: "Letters", schemeType: "LETTER", maxValue: 100, defaultScheme: false, template: false, bands: [{ id: "b1", label: "A", minValue: 90, maxValue: 100, sortOrder: 0 }, { id: "b2", label: "B", minValue: 80, maxValue: 89.99, sortOrder: 1 }] };
    expect(schemeFormFrom(scheme).bands.map((b) => b.label)).toEqual(["B", "A"]);
  });

  it("separates the school's own schemes from the country's templates", () => {
    const own = { id: "1", template: false } as Scheme;
    const template = { id: "2", template: true } as Scheme;
    expect(splitSchemes([own, template])).toEqual({ own: [own], templates: [template] });
  });

  it("moves an item and ignores a move off either end", () => {
    expect(moveItem(["a", "b", "c"], 0, 1)).toEqual(["b", "a", "c"]);
    expect(moveItem(["a", "b", "c"], 0, -1)).toEqual(["a", "b", "c"]);
    expect(moveItem(["a", "b", "c"], 2, 3)).toEqual(["a", "b", "c"]);
  });
});

describe("rubrics", () => {
  const filled = () => {
    const state = initialRubric();
    state.title = "Essay";
    state.criteria = [
      { title: "Ideas", description: "", weight: "2", levels: [{ label: "Weak", points: "1", description: "" }, { label: "Strong", points: "4", description: "" }] },
      { title: "Spelling", description: "", weight: "1", levels: [{ label: "Weak", points: "0", description: "" }, { label: "Strong", points: "3", description: "" }] },
    ];
    return state;
  };

  it("needs a title, a criterion with a title, two to ten labelled levels and numeric points", () => {
    expect(rubricProblems(initialRubric()).sort()).toEqual(["criterionTitle", "levelLabel", "levelPoints", "titleRequired"].sort());
    expect(rubricProblems(filled())).toEqual([]);
    const oneLevel = filled();
    oneLevel.criteria[0]!.levels = oneLevel.criteria[0]!.levels.slice(0, 1);
    expect(rubricProblems(oneLevel)).toEqual(["levelCount"]);
    expect(rubricProblems({ ...filled(), criteria: [] })).toEqual(["noCriteria"]);
    expect(rubricProblems({ ...filled(), criteria: Array.from({ length: 21 }, () => ({ ...emptyCriterion(), title: "x", levels: filled().criteria[0]!.levels })) })).toEqual(["tooManyCriteria"]);
  });

  it("previews the most points as the best level times the weight, summed", () => {
    expect(rubricMaxPoints(filled())).toBe(11);
  });

  it("builds the request and reads a rubric back", () => {
    const body = rubricBody(filled());
    expect(body).toMatchObject({ title: "Essay", visibility: "PRIVATE" });
    expect(body.criteria[0]).toEqual({ title: "Ideas", weight: 2, levels: [{ label: "Weak", points: 1 }, { label: "Strong", points: 4 }] });
    const rubric: Rubric = {
      id: "r1",
      title: "Essay",
      inUse: false,
      maxPoints: 11,
      mine: true,
      ownerId: "u1",
      visibility: "SCHOOL",
      criteria: [{ id: "c1", title: "Ideas", weight: 2, sortOrder: 0, levels: [{ id: "l1", label: "Weak", points: 1, sortOrder: 0 }, { id: "l2", label: "Strong", points: 4, sortOrder: 1 }] }],
    };
    expect(rubricFormFrom(rubric).criteria[0]!.levels.map((l) => l.points)).toEqual(["1", "4"]);

    const choices = { c1: { levelId: "l2", comment: "" } };
    expect(rubricPreview(rubric, choices)).toBe(8);
    expect(rubricComplete(rubric, choices)).toBe(true);
    expect(rubricComplete(rubric, {})).toBe(false);
    expect(rubricPreview(rubric, {})).toBe(0);
  });
});

describe("period grades", () => {
  const line = (over: Partial<PeriodGrade>): PeriodGrade => ({ id: "p1", academicPeriodId: "t1", studentId: "s1", subjectId: "m", status: "DRAFT", version: 1, ...over });

  it("reads a percentage from 0 to 100 and nothing else", () => {
    expect(parseOverride("85")).toBe(85);
    expect(parseOverride("85,5")).toBe(85.5);
    expect(parseOverride("100")).toBe(100);
    expect(parseOverride("100.5")).toBeNull();
    expect(parseOverride("-1")).toBeNull();
    expect(parseOverride("8.123")).toBeNull();
    expect(parseOverride("")).toBeNull();
  });

  it("lists one row per student of the class, with the line when there is one", () => {
    const students = [{ studentId: "s1", displayName: "A" }, { studentId: "s2", displayName: "B" }];
    const rows = periodRows(students, [line({ studentId: "s2", score: 80 })]);
    expect(rows.map((r) => [r.student.studentId, r.grade?.score])).toEqual([["s1", undefined], ["s2", 80]]);
  });

  it("says where the lines stand", () => {
    expect(periodState([])).toBe("none");
    expect(periodState([line({}), line({})])).toBe("draft");
    expect(periodState([line({ status: "PUBLISHED" }), line({ status: "PUBLISHED" })])).toBe("published");
    expect(periodState([line({ status: "PUBLISHED" }), line({})])).toBe("mixed");
    expect(isOverridden(line({ finalScore: 70 }))).toBe(true);
    expect(isOverridden(line({}))).toBe(false);
  });
});

describe("what families read", () => {
  const result = (over: Partial<FamilyResult>): FamilyResult => ({
    assessmentId: "a1",
    classId: "c1",
    title: "Test",
    assessmentType: "EXAM",
    absent: false,
    excused: false,
    publishedAt: "2026-12-01T10:00:00Z",
    rubricScores: [],
    ...over,
  });

  it("groups by subject in the order the API sent them and never sums or ranks", () => {
    const groups = bySubject([
      result({ assessmentId: "1", subjectId: "m", subjectName: "Maths", score: 3 }),
      result({ assessmentId: "2", subjectId: "e", subjectName: "English", score: 4 }),
      result({ assessmentId: "3", subjectId: "m", subjectName: "Maths", score: 5 }),
      result({ assessmentId: "4" }),
    ]);
    expect(groups.map((g) => [g.name, g.items.length])).toEqual([["Maths", 2], ["English", 1], [undefined, 1]]);
  });

  it("merges pages without repeating a result", () => {
    const a = result({ assessmentId: "1" });
    const b = result({ assessmentId: "2" });
    expect(mergeResults([{ items: [a, b] }, { items: [b] }]).map((r) => r.assessmentId)).toEqual(["1", "2"]);
    expect(mergeResults(undefined)).toEqual([]);
  });

  it("tells absent, excused, a mark and no mark apart", () => {
    expect(resultKind(result({ absent: true }))).toBe("absent");
    expect(resultKind(result({ excused: true }))).toBe("excused");
    expect(resultKind(result({ score: 0 }))).toBe("score");
    expect(resultKind(result({}))).toBe("none");
  });

  it("picks the period lines of a subject", () => {
    const lines = [{ subjectId: "m" }, { subjectId: "e" }] as never[];
    expect(periodLinesOf(lines, "m")).toHaveLength(1);
  });
});

describe("what the screens decide from the API's answers", () => {
  it("knows the feature-off answer and a 404", () => {
    const off = new ApiRequestError(403, { type: "x", title: "t", status: 403, code: "grading.feature_disabled" } as never);
    const other = new ApiRequestError(403, { type: "x", title: "t", status: 403, code: "grading.not_allowed" } as never);
    expect(isFeatureOff(off)).toBe(true);
    expect(isFeatureOff(other)).toBe(false);
    expect(isFeatureOff(new Error("x"))).toBe(false);
    expect(isNothingHere(new ApiRequestError(404))).toBe(true);
    expect(tabAvailable({ isSuccess: true, isError: false, error: null })).toBe(true);
    expect(tabAvailable({ isSuccess: false, isError: true, error: off })).toBe(false);
    expect(tabAvailable({ isSuccess: false, isError: true, error: other })).toBe(true);
    expect(tabAvailable({ isSuccess: false, isError: false, error: null })).toBe(false);
  });

  it("counts who has a mark, and makes only the writable unpublished columns editable", () => {
    expect(progressOf(assessment({ counts: { students: 10, marked: 5, absent: 2, excused: 1 } }))).toEqual({ marked: 8, of: 10, done: false });
    expect(progressOf(assessment({ counts: { students: 2, marked: 2, absent: 0, excused: 0 } })).done).toBe(true);
    expect(writableColumns([{ canWrite: true, status: "DRAFT" }, { canWrite: false, status: "GRADING" }, { canWrite: true, status: "PUBLISHED" }])).toEqual([true, false, false]);
  });
});
