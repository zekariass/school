import { describe, expect, it } from "vitest";
import { classFilterOptions, seenClasses } from "./plan";
import {
  alreadyAppointed,
  buildReviewerBody,
  buildTemplateBody,
  draftFromTemplate,
  emptyReviewerForm,
  emptyTemplateDraft,
  groupReviewers,
  moveField,
  newFieldDraft,
  nextKey,
  normalizeCode,
  ownTemplates,
  reviewerProblem,
  sharedTemplates,
  templateProblems,
} from "./setup";
import type { LessonPlanReviewer, Template } from "./types";

const template = (over: Partial<Template> = {}): Template => ({
  id: "t1",
  code: "SCHOOL_DAILY",
  name: { en: "Our daily plan" },
  planLevel: "DAILY",
  source: "SCHOOL",
  schoolId: "s1",
  active: true,
  isDefault: false,
  sample: false,
  templateVersion: 2,
  fields: [
    { key: "goals", type: "LONG_TEXT", required: true, maxLength: 2000, label: { en: "Goals", am: "ግቦች" } },
    { key: "steps", type: "ACTIVITIES", required: false, maxLength: 500, label: { en: "Steps" } },
  ],
  ...over,
});

describe("normalizeCode", () => {
  it("makes the upper-case code the API takes", () => {
    expect(normalizeCode(" daily plan-v2 ")).toBe("DAILY_PLAN_V2");
    expect(normalizeCode("weekly!")).toBe("WEEKLY");
  });
});

describe("a format draft", () => {
  it("starts with one section and is not valid until it has a code, a name and a heading", () => {
    const draft = emptyTemplateDraft();
    expect(draft.fields).toHaveLength(1);
    expect(templateProblems(draft).map((p) => p.kind)).toEqual(["code", "name", "label"]);
  });

  it("is valid with a code, one language of name and one language of heading", () => {
    const draft = emptyTemplateDraft();
    draft.code = "MY_DAILY";
    draft.names = { en: "My daily plan", am: "  " };
    draft.fields[0]!.labels = { am: "ግብ" };
    expect(templateProblems(draft)).toEqual([]);
    expect(buildTemplateBody(draft)).toEqual({
      code: "MY_DAILY",
      planLevel: "DAILY",
      name: { en: "My daily plan" },
      fields: [{ key: "section_1", type: "TEXT", required: false, maxLength: 300, label: { am: "ግብ" } }],
    });
  });

  it("names the section whose length or heading is wrong", () => {
    const draft = emptyTemplateDraft();
    draft.code = "MY_DAILY";
    draft.names = { en: "x" };
    draft.fields = [newFieldDraft([]), newFieldDraft(["section_1"])];
    draft.fields[0]!.labels = { en: "ok" };
    draft.fields[0]!.maxLength = "0";
    draft.fields[1]!.labels = { en: "x".repeat(201) };
    const problems = templateProblems(draft);
    expect(problems).toContainEqual({ kind: "maxLength", fieldId: draft.fields[0]!.id });
    expect(problems).toContainEqual({ kind: "labelTooLong", fieldId: draft.fields[1]!.id });
  });

  it("refuses more than 30 sections and none at all", () => {
    const draft = emptyTemplateDraft();
    draft.code = "MY_DAILY";
    draft.names = { en: "x" };
    draft.fields = [];
    expect(templateProblems(draft).map((p) => p.kind)).toContain("noFields");
    draft.fields = Array.from({ length: 31 }, () => newFieldDraft([]));
    draft.fields.forEach((f) => (f.labels = { en: "h" }));
    expect(templateProblems(draft).map((p) => p.kind)).toContain("tooManyFields");
  });

  it("a new version keeps the code, level and the sections' keys; a copy asks for a code", () => {
    const version = draftFromTemplate(template(), "version");
    expect(version.code).toBe("SCHOOL_DAILY");
    expect(version.locked).toBe(true);
    expect(version.fields.map((f) => f.key)).toEqual(["goals", "steps"]);
    expect(version.fields[0]!.labels).toEqual({ en: "Goals", am: "ግቦች" });
    expect(buildTemplateBody(version).fields.map((f) => f.maxLength)).toEqual([2000, 500]);
    const copy = draftFromTemplate(template({ source: "PLATFORM", schoolId: undefined, sample: true }), "copy");
    expect(copy.code).toBe("");
    expect(copy.locked).toBe(false);
    expect(templateProblems(copy).map((p) => p.kind)).toContain("code");
  });

  it("makes a key that is never one in use", () => {
    expect(nextKey([])).toBe("section_1");
    expect(nextKey(["goals", "section_2"])).toBe("section_3");
    expect(nextKey(["section_1", "section_2"])).toBe("section_3");
  });
});

describe("moveField", () => {
  it("moves a section and stays put at the ends", () => {
    expect(moveField(["a", "b", "c"], 1, -1)).toEqual(["b", "a", "c"]);
    expect(moveField(["a", "b", "c"], 1, 1)).toEqual(["a", "c", "b"]);
    expect(moveField(["a", "b"], 0, -1)).toEqual(["a", "b"]);
    expect(moveField(["a", "b"], 1, 1)).toEqual(["a", "b"]);
  });
});

describe("own and shared formats", () => {
  it("separates the school's formats from the shared ones, as the API says", () => {
    const own = template();
    const shared = template({ id: "t2", source: "PLATFORM", schoolId: undefined, sample: true });
    expect(ownTemplates([own, shared])).toEqual([own]);
    expect(sharedTemplates([own, shared])).toEqual([shared]);
    expect(ownTemplates(undefined)).toEqual([]);
  });
});

describe("reviewers", () => {
  const r = (id: string, userId: string, subjectId?: string, subjectName?: string): LessonPlanReviewer => ({ id, userId, displayName: userId, subjectId, subjectName });

  it("groups appointments by subject, every subject first", () => {
    const groups = groupReviewers([r("1", "u1", "math", "Mathematics"), r("2", "u2"), r("3", "u3", "math", "Mathematics"), r("4", "u1", "sci", "Science")]);
    expect(groups.map((g) => g.subjectName ?? "all")).toEqual(["all", "Mathematics", "Science"]);
    expect(groups[1]!.reviewers.map((x) => x.id)).toEqual(["1", "3"]);
    expect(groupReviewers(undefined)).toEqual([]);
  });

  it("needs a person; a subject is optional and left out for every subject", () => {
    expect(reviewerProblem(emptyReviewerForm())).toBe("person");
    expect(reviewerProblem({ userId: "u1", subjectId: "" })).toBeNull();
    expect(buildReviewerBody({ userId: "u1", subjectId: "" })).toEqual({ userId: "u1" });
    expect(buildReviewerBody({ userId: "u1", subjectId: "math" })).toEqual({ userId: "u1", subjectId: "math" });
  });

  it("spots the same appointment before the API does", () => {
    const list = [r("1", "u1", "math"), r("2", "u2")];
    expect(alreadyAppointed(list, { userId: "u1", subjectId: "math" })).toBe(true);
    expect(alreadyAppointed(list, { userId: "u1", subjectId: "" })).toBe(false);
    expect(alreadyAppointed(list, { userId: "u2", subjectId: "" })).toBe(true);
  });
});

describe("the class filter of a reviewer who is not allowed to read everything", () => {
  it("adds the classes the API listed to the person's own, once, sorted", () => {
    let seen: ReadonlyMap<string, string> = new Map();
    seen = seenClasses(seen, [
      { classId: "c2", className: "Grade 8B" },
      { classId: "c1", className: "Grade 7A" },
      { classId: "c2", className: "Grade 8B" },
      { classId: "c3" },
    ]);
    expect([...seen.keys()]).toEqual(["c2", "c1"]);
    expect(seenClasses(seen, [{ classId: "c1", className: "Grade 7A" }])).toBe(seen);
    expect(classFilterOptions([{ id: "c1", name: "Grade 7A" }, { id: "c9", name: "Grade 9" }], seen)).toEqual([
      { value: "c1", label: "Grade 7A" },
      { value: "c2", label: "Grade 8B" },
      { value: "c9", label: "Grade 9" },
    ]);
  });
});
