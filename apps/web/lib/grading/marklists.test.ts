import { messages } from "@school/i18n";
import { describe, expect, it } from "vitest";
import { amendmentBody, amendmentProblems, homeroomBody, homeroomFrom, initialAmendment, sheetLines } from "./marklist";
import { countingPlan, initialPlanForm, planAssessments, planCreateBody, planFormFrom, planProblems, planUpdateBody, weightPreview } from "./plan";
import { GRADING_SETTING_ID_LIST, gradingSettingId } from "./settings";
import type { Assessment, GradebookAssessment, MarklistRow, PeriodResult, Plan } from "./types";

const plan: Plan = {
  id: "pl1",
  classId: "c1",
  subjectId: "m",
  academicPeriodId: "t1",
  status: "LOCKED",
  version: 3,
  weightTotal: 100,
  components: [
    { id: "k1", name: "Tests", componentType: "TEST", weightPct: 40, maxScore: 40, dropLowestN: 1, sortOrder: 0, assessments: 2 },
    { id: "k2", name: "Final", componentType: "FINAL", weightPct: 60, maxScore: 60, dropLowestN: 0, sortOrder: 1, assessments: 0 },
  ],
};

describe("the assessment plan form", () => {
  it("checks only the shape: names, weights, maxima, drop-lowest and the reason of a locked plan", () => {
    expect(planProblems(initialPlanForm()).sort()).toEqual(["max", "name", "weight"]);
    const state = planFormFrom(plan);
    expect(planProblems(state)).toEqual([]);
    expect(planProblems(state, { reasonRequired: true })).toEqual(["reason"]);
    expect(planProblems({ ...state, components: [] })).toEqual(["noComponents"]);
    expect(planProblems({ ...state, components: [{ ...state.components[0]!, dropLowestN: "11" }] })).toEqual(["drop"]);
    expect(planProblems({ ...state, components: [{ ...state.components[0]!, weightPct: "100.5" }] })).toEqual(["weight"]);
  });

  it("does not insist that the weights add up (that is the API's rule at activation)", () => {
    const state = planFormFrom(plan);
    expect(planProblems({ ...state, components: [state.components[0]!] })).toEqual([]);
    expect(weightPreview({ ...state, components: [state.components[0]!] })).toBe(40);
  });

  it("keeps the ids of existing components and sends the version and the reason", () => {
    const body = planUpdateBody({ ...planFormFrom(plan), reasonCode: "CORRECTION" }, plan);
    expect(body.expectedVersion).toBe(3);
    expect(body.reasonCode).toBe("CORRECTION");
    expect(body.components.map((c) => c.id)).toEqual(["k1", "k2"]);
    const created = planCreateBody("m", "t1", { gradingSchemeId: "", reasonCode: "", components: [{ name: " Tests ", componentType: "TEST", weightPct: "33,5", maxScore: "20", dropLowestN: "" }] });
    expect(created).toEqual({ subjectId: "m", academicPeriodId: "t1", components: [{ name: "Tests", componentType: "TEST", weightPct: 33.5, maxScore: 20, dropLowestN: 0 }] });
  });

  it("counts a plan only once it is active or locked", () => {
    expect(countingPlan([{ ...plan, status: "DRAFT" }])).toBeUndefined();
    expect(countingPlan([plan])?.id).toBe("pl1");
    expect(countingPlan(undefined)).toBeUndefined();
  });

  it("joins the gradebook's assessments of the subject and period with the component each is in", () => {
    const columns = [{ id: "a1" }, { id: "a2" }, { id: "a3" }] as GradebookAssessment[];
    const all = [{ id: "a1", assessmentPlanComponentId: "k1" }, { id: "a2" }, { id: "a3", assessmentPlanComponentId: "other-plan" }] as Assessment[];
    expect(planAssessments(plan, columns, all).map((r) => r.componentId)).toEqual(["k1", undefined, undefined]);
  });
});

describe("marklist lines and amendments", () => {
  it("keeps the API's order of students", () => {
    const students = [
      { studentId: "s2", displayName: "Zed" },
      { studentId: "s1", displayName: "Abe" },
    ];
    const rows = [{ studentId: "s1", components: [], score: 99 }] as MarklistRow[];
    expect(sheetLines(students, rows).map((l) => [l.student.studentId, l.row?.score])).toEqual([
      ["s2", undefined],
      ["s1", 99],
    ]);
  });

  it("names the assessment for a mark and none for the period score", () => {
    expect(amendmentProblems(initialAmendment())).toEqual(["student", "assessment", "score"]);
    const state = { ...initialAmendment(), studentId: "s1", assessmentId: "a1", newScore: "0", note: "  " };
    expect(amendmentProblems(state)).toEqual([]);
    expect(amendmentBody(state)).toEqual({ studentId: "s1", target: "RESULT", assessmentId: "a1", newScore: 0, reasonCode: "MARKING_ERROR" });
    expect(amendmentBody({ ...state, target: "PERIOD_GRADE", newScore: "71,5", note: " seen " })).toEqual({
      studentId: "s1",
      target: "PERIOD_GRADE",
      newScore: 71.5,
      reasonCode: "MARKING_ERROR",
      note: "seen",
    });
    expect(amendmentProblems({ ...state, note: "x".repeat(301) })).toEqual(["note"]);
  });

  it("sends the promotion decision only in the last period of the year", () => {
    const result = { id: "r1", studentId: "s1", status: "DRAFT", version: 4, promotionDecision: "NONE", conductLabel: "Good" } as PeriodResult;
    const state = { ...homeroomFrom(result), promotionDecision: "PROMOTED" as const };
    expect(homeroomBody(state, result, false)).toEqual({ conductLabel: "Good", homeroomComment: "", expectedVersion: 4 });
    expect(homeroomBody(state, result, true).promotionDecision).toBe("PROMOTED");
  });
});

describe("the grading settings", () => {
  it("has a title and a description for every setting, in both languages", () => {
    expect(gradingSettingId("grading.rank.visibility")).toBe("rankVisibility");
    expect(gradingSettingId("toString")).toBeNull();
    for (const language of [messages.en, messages.am]) {
      const texts = language.school.grading.settings as unknown as Record<string, { title?: string; description?: string }>;
      for (const id of GRADING_SETTING_ID_LIST) expect(texts[id]?.title && texts[id]?.description, id).toBeTruthy();
    }
  });
});
