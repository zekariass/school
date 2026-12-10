import { describe, expect, it } from "vitest";
import { EMPTY_LEARNER, FIRST_NAME_MAX, LEARNERS_MAX, createBody, draftOf, hasProblems, learnerProblems, mayAddLearner, mayChangeLearner, mayDeleteLearner, splitLearners, updateBody } from "./learners";
import type { Learner } from "./types";

const NOW = { year: 2026, month: 12 };
const GRADE = "33333333-3333-4333-8333-333333333333";
const draft = (over: Partial<typeof EMPTY_LEARNER> = {}) => ({ ...EMPTY_LEARNER, firstName: "Sara", birthMonth: "3", birthYear: "2018", ...over });

describe("adding a child asks only for what the API keeps", () => {
  it("accepts a first name, a month and a year", () => {
    expect(learnerProblems(draft(), NOW)).toEqual({});
  });

  it("refuses an empty or too long first name, counted in characters people see", () => {
    expect(learnerProblems(draft({ firstName: "  " }), NOW)).toEqual({ firstName: "nameRequired" });
    expect(learnerProblems(draft({ firstName: "a".repeat(FIRST_NAME_MAX + 1) }), NOW)).toEqual({ firstName: "nameLong" });
    expect(learnerProblems(draft({ firstName: "ዓ".repeat(FIRST_NAME_MAX) }), NOW)).toEqual({});
  });

  it("refuses a month outside 1 to 12 and a year that is not four digits or is not plausible", () => {
    expect(learnerProblems(draft({ birthMonth: "" }), NOW)).toEqual({ birthMonth: "monthInvalid" });
    expect(learnerProblems(draft({ birthMonth: "13" }), NOW)).toEqual({ birthMonth: "monthInvalid" });
    expect(learnerProblems(draft({ birthYear: "18" }), NOW)).toEqual({ birthYear: "yearInvalid" });
    expect(learnerProblems(draft({ birthYear: "2027" }), NOW)).toEqual({ birthYear: "yearInvalid" });
    expect(learnerProblems(draft({ birthYear: "1990" }), NOW)).toEqual({ birthYear: "yearInvalid" });
  });

  it("refuses a month that has not happened yet this year", () => {
    expect(learnerProblems(draft({ birthMonth: "12", birthYear: "2026" }), NOW)).toEqual({});
    expect(learnerProblems(draft({ birthMonth: "12", birthYear: "2026" }), { year: 2026, month: 6 })).toEqual({ birthMonth: "future" });
    expect(hasProblems({})).toBe(false);
    expect(hasProblems({ firstName: "nameRequired" })).toBe(true);
  });

  it("sends an OWN learner with the typed values only, and a grade only when chosen", () => {
    expect(createBody(draft({ firstName: "  Sara " }))).toEqual({ kind: "OWN", firstName: "Sara", birthMonth: 3, birthYear: 2018 });
    expect(createBody(draft({ gradeLevelId: GRADE }))).toEqual({ kind: "OWN", firstName: "Sara", birthMonth: 3, birthYear: 2018, gradeLevelId: GRADE });
  });

  it("never puts a surname, a school or a contact into the request", () => {
    expect(Object.keys(createBody(draft({ gradeLevelId: GRADE }))).sort()).toEqual(["birthMonth", "birthYear", "firstName", "gradeLevelId", "kind"]);
  });
});

describe("editing sends only what changed", () => {
  const saved: Learner = { id: "l1", kind: "OWN", firstName: "Sara", birthMonth: 3, birthYear: 2018, grade: { id: GRADE } };

  it("turns a saved learner into the form's draft", () => {
    expect(draftOf(saved)).toEqual({ firstName: "Sara", birthMonth: "3", birthYear: "2018", gradeLevelId: GRADE });
  });

  it("sends nothing when nothing changed", () => {
    expect(updateBody(draftOf(saved), saved)).toBeNull();
  });

  it("sends the changed fields, and clears a removed grade", () => {
    expect(updateBody({ ...draftOf(saved), firstName: "Sarah" }, saved)).toEqual({ firstName: "Sarah" });
    expect(updateBody({ ...draftOf(saved), birthYear: "2017", birthMonth: "4" }, saved)).toEqual({ birthMonth: 4, birthYear: 2017 });
    expect(updateBody({ ...draftOf(saved), gradeLevelId: "" }, saved)).toEqual({ clearGradeLevel: true });
  });
});

describe("the list", () => {
  const list: Learner[] = [
    { id: "a", kind: "LINKED", firstName: "Liya" },
    { id: "b", kind: "OWN", firstName: "Sara" },
    { id: "c", kind: "SELF", firstName: "Me" },
    { id: "d", kind: "OWN", firstName: "Dawit" },
  ];

  it("splits by kind and keeps the API's order inside a kind", () => {
    const groups = splitLearners(list);
    expect(groups.linked.map((l) => l.id)).toEqual(["a"]);
    expect(groups.own.map((l) => l.id)).toEqual(["b", "d"]);
    expect(groups.self.map((l) => l.id)).toEqual(["c"]);
    expect(splitLearners(undefined)).toEqual({ self: [], linked: [], own: [] });
  });

  it("lets only an added child be edited, and a linked child never be removed here", () => {
    expect(mayChangeLearner({ kind: "OWN" })).toBe(true);
    expect(mayChangeLearner({ kind: "LINKED" })).toBe(false);
    expect(mayChangeLearner({ kind: "SELF" })).toBe(false);
    expect(mayDeleteLearner({ kind: "LINKED" })).toBe(false);
    expect(mayDeleteLearner({ kind: "OWN" })).toBe(true);
  });

  it("stops offering to add at the limit", () => {
    expect(mayAddLearner(list)).toBe(true);
    expect(mayAddLearner(Array.from({ length: LEARNERS_MAX }, (_, i) => ({ id: String(i), kind: "OWN" as const })))).toBe(false);
  });
});
