import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { navItems, type SchoolAccess } from "@/lib/school/access";
import { offersLessonPlans, plansTabs, startsNewRevision } from "./access";
import { activitiesOf, contentProblems, formFromContent, missingRequired, newRow, problemSections, toContent, totalMinutes } from "./content";
import { buildCreateBody, buildOverwriteBody, buildUpdateBody, initialNewPlan, newPlanProblems, parentLevel, planWhen, reviewProblem, weekOf } from "./plan";
import { lessonPlanSettingId } from "./settings";
import { LIMITS, type Capabilities, type TemplateField } from "./types";

const caps = (over: Partial<Capabilities> = {}): Capabilities => ({
  enabled: true,
  canCreate: false,
  canReview: false,
  canReadAll: false,
  canManage: false,
  timetableAvailable: false,
  ...over,
});

/** A template the code has never seen: sections come from the data. */
const FIELDS: TemplateField[] = [
  { key: "aim", type: "TEXT", required: true, maxLength: 10, label: { en: "Aim" } },
  { key: "story", type: "LONG_TEXT", required: false, maxLength: 20, label: { en: "Story" } },
  { key: "steps", type: "ACTIVITIES", required: true, maxLength: 15, label: { en: "Steps" } },
];

describe("what the screens offer", () => {
  it("offers lesson plans only where they are on and the API says the person can do something", () => {
    expect(offersLessonPlans(undefined)).toBe(false);
    expect(offersLessonPlans(caps({ enabled: false, canCreate: true }))).toBe(false);
    expect(offersLessonPlans(caps())).toBe(false);
    for (const key of ["canCreate", "canReview", "canReadAll", "canManage"] as const) expect(offersLessonPlans(caps({ [key]: true }))).toBe(true);
  });

  it("builds the tabs from the capabilities", () => {
    expect(plansTabs(caps({ enabled: false }))).toEqual([]);
    expect(plansTabs(caps({ canCreate: true }))).toEqual(["mine"]);
    expect(plansTabs(caps({ canCreate: true, canReview: true }))).toEqual(["mine", "review", "all"]);
    expect(plansTabs(caps({ canReview: true }))).toEqual(["review", "all"]);
    expect(plansTabs(caps({ canReadAll: true }))).toEqual(["all"]);
    expect(plansTabs(caps())).toEqual(["mine"]);
  });

  it("puts the menu entry only where asked and only for people who work at the school", () => {
    const teacher: SchoolAccess = { permissions: new Set(), isTeacher: true, isStaff: false, isStudent: false };
    const student: SchoolAccess = { permissions: new Set(), isTeacher: false, isStaff: false, isStudent: true };
    expect(navItems(teacher)).not.toContain("lessonPlans");
    expect(navItems(teacher, { lessonPlansEnabled: true })).toContain("lessonPlans");
    expect(navItems(student, { lessonPlansEnabled: true })).not.toContain("lessonPlans");
  });

  it("warns before a change to anything that was submitted", () => {
    expect(startsNewRevision("DRAFT")).toBe(false);
    expect(startsNewRevision("ARCHIVED")).toBe(false);
    for (const status of ["SUBMITTED", "APPROVED", "CHANGES_REQUESTED"] as const) expect(startsNewRevision(status)).toBe(true);
  });

  it("names the module's setting", () => {
    expect(lessonPlanSettingId("lesson_plans.notify_on_review")).toBe("notifyOnReview");
    expect(lessonPlanSettingId("timetable.notify_guardians")).toBeNull();
  });
});

describe("content under a template", () => {
  it("reads and writes the sections the template names, leaving empty ones and empty rows out", () => {
    const state = formFromContent(FIELDS, { aim: "Count", steps: [{ description: "Sing", minutes: 5 }], unknown: "x" });
    state.texts.story = "   ";
    state.activities.steps!.push(newRow("", ""), newRow(" Draw ", ""));
    expect(toContent(FIELDS, state)).toEqual({ aim: "Count", steps: [{ description: "Sing", minutes: 5 }, { description: "Draw" }] });
    expect(Object.keys(toContent(FIELDS, state))).toEqual(["aim", "steps"]);
  });

  it("says what the API would refuse, by section", () => {
    const state = formFromContent(FIELDS, {});
    state.texts.aim = "a".repeat(11);
    state.activities.steps = [newRow("", "5")];
    expect(contentProblems(FIELDS, state)).toEqual({ aim: "tooLong", steps: "activityDescription" });
    for (const minutes of ["0", "601", "1.5", "ten", "-1"]) {
      state.activities.steps = [newRow("Sing", minutes)];
      expect(contentProblems(FIELDS, state).steps, minutes).toBe("activityMinutes");
    }
    state.texts.aim = "short";
    state.activities.steps = [newRow("Sing", "600"), newRow("Draw", "")];
    expect(contentProblems(FIELDS, state)).toEqual({});
    state.activities.steps = Array.from({ length: LIMITS.activities + 1 }, () => newRow("x"));
    expect(contentProblems(FIELDS, state).steps).toBe("tooManyActivities");
  });

  it("counts characters, not code units", () => {
    const state = formFromContent(FIELDS, {});
    state.texts.aim = "😀".repeat(10);
    expect(contentProblems(FIELDS, state)).toEqual({});
  });

  it("lists the required sections that a submission still needs", () => {
    expect(missingRequired(FIELDS, {}).map((f) => f.key)).toEqual(["aim", "steps"]);
    expect(missingRequired(FIELDS, { aim: "x", steps: [] }).map((f) => f.key)).toEqual(["steps"]);
    expect(missingRequired(FIELDS, { aim: "x", steps: [{ description: "y" }] })).toEqual([]);
  });

  it("ignores values of another shape and adds the minutes up", () => {
    expect(activitiesOf("nope")).toEqual([]);
    expect(activitiesOf([null, { minutes: 3 }, { description: "a" }, { description: "b", minutes: 7 }])).toEqual([{ description: "a" }, { description: "b", minutes: 7 }]);
    expect(totalMinutes([{ minutes: 3 }, {}, { minutes: 7 }])).toBe(10);
  });

  it("reads the section keys a refusal names", () => {
    const one = new ApiRequestError(400, { code: "lesson_plan.content_too_long", field: "aim" } as never);
    const many = new ApiRequestError(422, { code: "lesson_plan.required_fields_missing", fields: ["aim", "steps"] } as never);
    expect(problemSections(one)).toEqual(["aim"]);
    expect(problemSections(many)).toEqual(["aim", "steps"]);
    expect(problemSections(new Error("x"))).toEqual([]);
  });
});

describe("the forms", () => {
  const filled = { ...initialNewPlan("2026-12-03"), classId: "c", subjectId: "s", title: " Fractions " };

  it("sends only the fields of the chosen level", () => {
    expect(buildCreateBody({ ...filled, planLevel: "DAILY", academicPeriodId: "p" })).toEqual({ planLevel: "DAILY", classId: "c", subjectId: "s", title: "Fractions", planDate: "2026-12-03" });
    // 3 December 2026 is a Thursday: its week starts on Monday 30 November.
    expect(buildCreateBody({ ...filled, planLevel: "WEEKLY", parentPlanId: "up", templateId: "t" })).toEqual({
      planLevel: "WEEKLY",
      classId: "c",
      subjectId: "s",
      title: "Fractions",
      templateId: "t",
      weekStart: "2026-11-30",
      parentPlanId: "up",
    });
    expect(buildCreateBody({ ...filled, planLevel: "TERM", academicPeriodId: "p" })).toEqual({ planLevel: "TERM", classId: "c", subjectId: "s", title: "Fractions", academicPeriodId: "p" });
    expect(buildCreateBody({ ...filled, planLevel: "ANNUAL", parentPlanId: "up" })).toEqual({ planLevel: "ANNUAL", classId: "c", subjectId: "s", title: "Fractions" });
  });

  it("says what is missing", () => {
    expect(newPlanProblems({ ...initialNewPlan(""), planLevel: "DAILY" })).toEqual(["classRequired", "subjectRequired", "titleRequired", "dateRequired"]);
    expect(newPlanProblems({ ...filled, planLevel: "TERM" })).toEqual(["periodRequired"]);
    expect(newPlanProblems({ ...filled, title: "a".repeat(201) })).toEqual(["titleTooLong"]);
    expect(newPlanProblems(filled)).toEqual([]);
    expect(parentLevel("ANNUAL")).toBeNull();
    expect(parentLevel("DAILY")).toBe("WEEKLY");
    expect(weekOf("2026-12-06")).toEqual({ from: "2026-11-30", to: "2026-12-06" });
    expect(weekOf("")).toBeNull();
  });

  it("sends only what changed, with the version the form was opened on", () => {
    const stored = { title: "Fractions", parentPlanId: "up", content: { aim: "Count", steps: [{ minutes: 5, description: "Sing" }] }, version: 4 };
    const same = { title: "Fractions", parentPlanId: "up", content: formFromContent(FIELDS, stored.content) };
    expect(buildUpdateBody(FIELDS, same, stored)).toBeNull();
    expect(buildUpdateBody(FIELDS, { ...same, title: "Halves" }, stored)).toEqual({ version: 4, title: "Halves" });
    expect(buildUpdateBody(FIELDS, { ...same, parentPlanId: "" }, stored)).toEqual({ version: 4, clearParent: true });
    const edited = { ...same, content: { ...same.content, texts: { ...same.content.texts, aim: "Add" } } };
    expect(buildUpdateBody(FIELDS, edited, stored)).toEqual({ version: 4, content: { aim: "Add", steps: [{ description: "Sing", minutes: 5 }] } });
    expect(buildOverwriteBody(FIELDS, edited, 9)).toEqual({ version: 9, title: "Fractions", content: { aim: "Add", steps: [{ description: "Sing", minutes: 5 }] }, parentPlanId: "up" });
  });

  it("needs a comment only to ask for changes", () => {
    expect(reviewProblem("APPROVED", "")).toBeNull();
    expect(reviewProblem("CHANGES_REQUESTED", "  ")).toBe("commentRequired");
    expect(reviewProblem("CHANGES_REQUESTED", "More time")).toBeNull();
    expect(reviewProblem("APPROVED", "a".repeat(2001))).toBe("commentTooLong");
  });

  it("shows a day, a week or no date", () => {
    expect(planWhen({ planDate: "2026-12-03" })).toEqual({ kind: "day", date: "2026-12-03" });
    expect(planWhen({ weekStart: "2026-11-30" })).toEqual({ kind: "week", date: "2026-11-30" });
    expect(planWhen({})).toBeNull();
  });
});
