import { describe, expect, it } from "vitest";
import { canOfferMastery, canOpenMasteryTab, cleanNote, dedupe, filledSteps, hasBasisNote, isMasteryLevel, levelCounts, levelIndex, scorePercent } from "./mastery";

describe("levels", () => {
  it("orders the five levels from not started to mastered", () => {
    expect(["NOT_STARTED", "EMERGING", "DEVELOPING", "PROFICIENT", "MASTERED"].map(levelIndex)).toEqual([0, 1, 2, 3, 4]);
    expect(filledSteps("NOT_STARTED")).toBe(0);
    expect(filledSteps("MASTERED")).toBe(4);
  });

  it("treats an unknown level as the lowest, never as a high one", () => {
    expect(levelIndex("SOMETHING_NEW")).toBe(0);
    expect(isMasteryLevel("SOMETHING_NEW")).toBe(false);
    expect(isMasteryLevel("PROFICIENT")).toBe(true);
  });

  it("counts what is listed", () => {
    const counts = levelCounts([{ level: "EMERGING" }, { level: "EMERGING" }, { level: "MASTERED" }, { level: "NOPE" }]);
    expect(counts).toEqual({ NOT_STARTED: 0, EMERGING: 2, DEVELOPING: 0, PROFICIENT: 0, MASTERED: 1 });
  });
});

describe("who is offered what (the API decides again)", () => {
  it("offers recording only for a class the API lists with a subject the person may decide for", () => {
    const caps = { canRecordMastery: true, masteryScopes: [{ classId: "c1", subjectIds: ["math"] }, { classId: "c2", subjectIds: [] }] };
    expect(canOfferMastery(caps, "c1")).toBe(true);
    // another class, a class with no subject, an unknown class
    expect(canOfferMastery(caps, "c3")).toBe(false);
    expect(canOfferMastery(caps, "c2")).toBe(false);
    expect(canOfferMastery(caps, undefined)).toBe(false);
    // the flag decides first, and nothing is offered before the answer is there
    expect(canOfferMastery({ canRecordMastery: false, masteryScopes: caps.masteryScopes }, "c1")).toBe(false);
    expect(canOfferMastery({ canRecordMastery: true, masteryScopes: [] }, "c1")).toBe(false);
    expect(canOfferMastery(undefined, "c1")).toBe(false);
  });

  it("opens the class tab only for a teacher of the class where the school has the curriculum on", () => {
    expect(canOpenMasteryTab("TEACHER", true)).toBe(true);
    expect(canOpenMasteryTab("TEACHER", false)).toBe(false);
    expect(canOpenMasteryTab(null, true)).toBe(false);
    expect(canOpenMasteryTab("STUDENT", true)).toBe(false);
  });
});

describe("evidence and notes", () => {
  it("shows a score as a whole percentage and nothing when there is none", () => {
    expect(scorePercent(0.756)).toBe(76);
    expect(scorePercent(1)).toBe(100);
    expect(scorePercent(0)).toBe(0);
    expect(scorePercent(undefined)).toBeNull();
    expect(scorePercent(null)).toBeNull();
    expect(scorePercent(Number.NaN)).toBeNull();
    expect(scorePercent(1.4)).toBe(100);
  });

  it("shows the basis note only when the API sent one", () => {
    expect(hasBasisNote({ basisNote: "Solid on fractions" })).toBe(true);
    expect(hasBasisNote({ basisNote: "   " })).toBe(false);
    expect(hasBasisNote({})).toBe(false);
  });

  it("trims a note and leaves an empty one out of the request", () => {
    expect(cleanNote("  ok  ")).toBe("ok");
    expect(cleanNote("   ")).toBeUndefined();
  });

  it("drops a row repeated by paging", () => {
    expect(dedupe([{ id: "a" }, { id: "b" }, { id: "a" }])).toEqual([{ id: "a" }, { id: "b" }]);
  });
});
