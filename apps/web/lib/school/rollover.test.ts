import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import {
  canResume,
  choicesFingerprint,
  classSkipReason,
  commitProblem,
  conflictCode,
  emptyChoices,
  hasWork,
  orderedClasses,
  placesInClass,
  previewBody,
  previewIsStale,
  setClassChoice,
  studentSkipReason,
  toggleHeldBack,
  yearsReady,
  type PlannedClass,
  type RolloverPlan,
} from "./rollover";

const FROM = "00000000-0000-7000-8000-000000000001";
const TO = "00000000-0000-7000-8000-000000000002";
const A = "00000000-0000-7000-8000-00000000000a";
const B = "00000000-0000-7000-8000-00000000000b";

function planned(over: Partial<PlannedClass> = {}): PlannedClass {
  return { sourceClassId: A, name: "8A", status: "PLANNED", moves: [], skippedStudents: [], ...over };
}

function plan(classes: PlannedClass[], totals: Partial<RolloverPlan["totals"]> = {}): RolloverPlan {
  return {
    classes,
    conflicts: [],
    fingerprint: "f",
    totals: { classesToCreate: 0, classesToReuse: 0, conflicts: 0, graduating: 0, heldBack: 0, promoted: 0, skippedStudents: 0, sourceClasses: classes.length, ...totals },
  };
}

describe("the preview request", () => {
  it("needs two different years", () => {
    expect(yearsReady({ fromYearId: FROM, toYearId: TO })).toBe(true);
    expect(yearsReady({ fromYearId: FROM, toYearId: FROM })).toBe(false);
    expect(yearsReady({ fromYearId: FROM, toYearId: "" })).toBe(false);
  });

  it("sends only what was chosen, in a stable order", () => {
    let choices = emptyChoices(FROM, TO);
    expect(previewBody(choices)).toEqual({ fromYearId: FROM, toYearId: TO, copyLeadTeacher: false });

    choices = toggleHeldBack(toggleHeldBack(choices, B), A);
    choices = setClassChoice(choices, B, { name: "  9 Blue  " });
    choices = setClassChoice(choices, A, { targetGradeLevelId: TO });
    expect(previewBody(choices)).toEqual({
      fromYearId: FROM,
      toYearId: TO,
      copyLeadTeacher: false,
      heldBackStudentIds: [A, B],
      classOverrides: [
        { sourceClassId: A, targetGradeLevelId: TO },
        { sourceClassId: B, name: "9 Blue" },
      ],
    });
  });

  it("drops an override that changes nothing, and a skipped class sends only skip", () => {
    let choices = setClassChoice(emptyChoices(FROM, TO), A, { name: "   ", targetGradeLevelId: "" });
    expect(previewBody(choices).classOverrides).toBeUndefined();
    choices = setClassChoice(choices, A, { skip: true, name: "ignored" });
    expect(previewBody(choices).classOverrides).toEqual([{ sourceClassId: A, skip: true }]);
  });

  it("toggles a held-back student off again", () => {
    const choices = toggleHeldBack(toggleHeldBack(emptyChoices(FROM, TO), A), A);
    expect(previewBody(choices).heldBackStudentIds).toBeUndefined();
  });

  it("is stale as soon as a choice differs from the previewed one", () => {
    const choices = emptyChoices(FROM, TO);
    const shown = choicesFingerprint(choices);
    expect(previewIsStale(shown, choices)).toBe(false);
    expect(previewIsStale(shown, { ...choices, copyLeadTeacher: true })).toBe(true);
    expect(previewIsStale(null, choices)).toBe(true);
    // The order of clicks does not matter: the same set of students is the same request.
    const one = toggleHeldBack(toggleHeldBack(choices, A), B);
    const two = toggleHeldBack(toggleHeldBack(choices, B), A);
    expect(choicesFingerprint(one)).toBe(choicesFingerprint(two));
  });
});

describe("reading the plan", () => {
  it("places every student of a class", () => {
    const places = placesInClass(
      planned({
        moves: [
          { kind: "PROMOTE", studentIds: [A], targetClassName: "9A", targetGradeLevelName: "Grade 9", existingClassId: TO },
          { kind: "REPEAT", studentIds: [B], targetClassName: "8A", targetGradeLevelName: "Grade 8" },
          { kind: "GRADUATE", studentIds: ["g"] },
        ],
        skippedStudents: [{ studentId: "s", reason: "NOT_ENROLLED" }],
      }),
    );
    expect(places.get(A)).toEqual({ kind: "PROMOTE", targetClassName: "9A", targetGradeLevelName: "Grade 9", reused: true });
    expect(places.get(B)).toMatchObject({ kind: "REPEAT", reused: false });
    expect(places.get("g")).toEqual({ kind: "GRADUATE" });
    expect(places.get("s")).toEqual({ kind: "SKIPPED", reason: "NOT_ENROLLED" });
  });

  it("lists planned classes first, by name with numbers in order", () => {
    const names = orderedClasses(
      plan([
        planned({ name: "10A" }),
        planned({ name: "9B", status: "SKIPPED" }),
        planned({ name: "9A" }),
        planned({ name: "8C", status: "EMPTY" }),
      ]),
    ).map((c) => c.name);
    expect(names).toEqual(["9A", "10A", "8C", "9B"]);
  });

  it("has work only when somebody moves", () => {
    expect(hasWork(plan([planned()]))).toBe(false);
    expect(hasWork(plan([planned()], { graduating: 1 }))).toBe(true);
  });

  it("maps unknown codes to OTHER", () => {
    expect(conflictCode("MULTIPLE_CLASSES")).toBe("MULTIPLE_CLASSES");
    expect(conflictCode("SOMETHING_NEW")).toBe("OTHER");
    expect(classSkipReason("CLASS_ARCHIVED")).toBe("CLASS_ARCHIVED");
    expect(classSkipReason(undefined)).toBe("OTHER");
    expect(studentSkipReason("NOT_ENROLLED")).toBe("NOT_ENROLLED");
    expect(studentSkipReason("NEW")).toBe("OTHER");
  });
});

describe("jobs and refusals", () => {
  it("resumes only a job that stopped half way", () => {
    expect(canResume({ status: "COMMITTING" })).toBe(true);
    expect(canResume({ status: "COMPLETED" })).toBe(false);
    expect(canResume({ status: "PREVIEWED" })).toBe(false);
  });

  it("reads the commit refusals by their code", () => {
    const problem = (code: string) => new ApiRequestError(409, { code, title: "t", status: 409 } as never);
    expect(commitProblem(problem("rollover.plan_changed"))).toBe("planChanged");
    expect(commitProblem(problem("rollover.cancelled"))).toBe("superseded");
    expect(commitProblem(problem("rollover.not_found"))).toBe("notFound");
    expect(commitProblem(problem("other"))).toBe("other");
    expect(commitProblem(new Error("x"))).toBe("other");
  });
});
