import { describe, expect, it } from "vitest";
import {
  applyOutcomes,
  buildEntry,
  cellKey,
  cellText,
  formatScore,
  inBatches,
  isDirty,
  keepMine,
  keepTheirs,
  newer,
  parseCell,
  rejectionKey,
  statusOf,
  tally,
  type GridState,
} from "./entry";
import type { GradingResult, ResultOutcome } from "./types";

function result(over: Partial<GradingResult> = {}): GradingResult {
  return { assessmentId: "a1", studentId: "s1", absent: false, excused: false, status: "DRAFT", version: 1, rubricScores: [], score: 17, ...over };
}

describe("parseCell", () => {
  it("reads marks, A and E", () => {
    expect(parseCell("")).toEqual({ kind: "blank" });
    expect(parseCell("  ")).toEqual({ kind: "blank" });
    expect(parseCell("17")).toEqual({ kind: "score", score: 17 });
    expect(parseCell("17.5")).toEqual({ kind: "score", score: 17.5 });
    expect(parseCell("17,25")).toEqual({ kind: "score", score: 17.25 });
    expect(parseCell("0")).toEqual({ kind: "score", score: 0 });
    expect(parseCell("a")).toEqual({ kind: "absent" });
    expect(parseCell("A")).toEqual({ kind: "absent" });
    expect(parseCell("e")).toEqual({ kind: "excused" });
  });

  it("refuses what is not a mark (the API decides the range, never the grid)", () => {
    expect(parseCell("abc")).toEqual({ kind: "invalid", problem: "notNumber" });
    expect(parseCell("1.2.3")).toEqual({ kind: "invalid", problem: "notNumber" });
    expect(parseCell("-3")).toEqual({ kind: "invalid", problem: "negative" });
    expect(parseCell("1.234")).toEqual({ kind: "invalid", problem: "tooManyDecimals" });
    // 9999 is not refused here: whether it is above the maximum is for the API (a REJECTED entry with its code).
    expect(parseCell("9999")).toEqual({ kind: "score", score: 9999 });
  });

  it("takes no number where a rubric computes the mark, but still takes A, E and blank", () => {
    expect(parseCell("12", { rubric: true })).toEqual({ kind: "invalid", problem: "rubricOnly" });
    expect(parseCell("A", { rubric: true })).toEqual({ kind: "absent" });
    expect(parseCell("", { rubric: true })).toEqual({ kind: "blank" });
  });
});

describe("what a cell shows", () => {
  it("formats stored results", () => {
    expect(cellText(undefined)).toBe("");
    expect(cellText(result({ score: 17 }))).toBe("17");
    expect(cellText(result({ score: 17.5 }))).toBe("17.5");
    expect(cellText(result({ score: undefined }))).toBe("");
    expect(cellText(result({ absent: true, score: undefined }))).toBe("A");
    expect(cellText(result({ excused: true, score: undefined }))).toBe("E");
    expect(formatScore(7.1)).toBe("7.1");
    expect(formatScore(7)).toBe("7");
    expect(formatScore(7.126)).toBe("7.13");
  });

  it("is dirty only when the draft says something other than what is stored", () => {
    const base = result({ score: 17 });
    expect(isDirty(undefined, base)).toBe(false);
    expect(isDirty({ text: "17" }, base)).toBe(false);
    expect(isDirty({ text: "17.0" }, base)).toBe(false);
    expect(isDirty({ text: "17,5" }, base)).toBe(true);
    expect(isDirty({ text: "a" }, base)).toBe(true);
    expect(isDirty({ text: "" }, undefined)).toBe(false);
    expect(isDirty({ text: "17", feedback: "Well done" }, base)).toBe(true);
    expect(isDirty({ text: "17", rubricScores: [] }, base)).toBe(true);
  });
});

describe("the entry that carries a draft", () => {
  it("is the full state of the result with the version the editor saw", () => {
    expect(buildEntry("s1", { text: "18" }, result({ version: 3 }))).toEqual({ ok: true, entry: { studentId: "s1", expectedVersion: 3, score: 18 } });
    expect(buildEntry("s1", { text: "18" }, undefined)).toEqual({ ok: true, entry: { studentId: "s1", score: 18 } });
    expect(buildEntry("s1", { text: "A" }, result())).toEqual({ ok: true, entry: { studentId: "s1", expectedVersion: 1, absent: true } });
    expect(buildEntry("s1", { text: "e" }, undefined)).toEqual({ ok: true, entry: { studentId: "s1", excused: true } });
  });

  it("clears a stored mark with an empty entry and sends nothing for a blank cell over nothing", () => {
    expect(buildEntry("s1", { text: "" }, result({ version: 2 }))).toEqual({ ok: true, entry: { studentId: "s1", expectedVersion: 2 } });
    expect(buildEntry("s1", { text: "" }, undefined)).toBeNull();
  });

  it("sends the feedback only when the draft carries it (absent = unchanged, empty = cleared)", () => {
    expect(buildEntry("s1", { text: "18" }, result(), {})).toEqual({ ok: true, entry: { studentId: "s1", expectedVersion: 1, score: 18 } });
    expect(buildEntry("s1", { text: "18", feedback: "Good" }, result())).toEqual({ ok: true, entry: { studentId: "s1", expectedVersion: 1, score: 18, feedback: "Good" } });
    expect(buildEntry("s1", { text: "18", feedback: "" }, result())).toEqual({ ok: true, entry: { studentId: "s1", expectedVersion: 1, score: 18, feedback: "" } });
  });

  it("sends the rubric levels and no score for a rubric assessment", () => {
    const levels = [{ criterionId: "c1", levelId: "l1" }];
    expect(buildEntry("s1", { text: "6", rubricScores: levels }, undefined, { rubric: true })).toEqual({ ok: true, entry: { studentId: "s1", rubricScores: levels } });
  });

  it("reports what cannot be sent instead of guessing", () => {
    expect(buildEntry("s1", { text: "x" }, undefined)).toEqual({ ok: false, problem: "notNumber" });
    expect(buildEntry("s1", { text: "5" }, undefined, { rubric: true })).toEqual({ ok: false, problem: "rubricOnly" });
  });
});

describe("batches", () => {
  it("splits at 200 entries, the most one call may carry", () => {
    const entries = Array.from({ length: 450 }, (_, i) => i);
    const batches = inBatches(entries);
    expect(batches.map((b) => b.length)).toEqual([200, 200, 50]);
    expect(inBatches([])).toEqual([]);
  });
});

describe("what the API answered, entry by entry", () => {
  const state: GridState = {
    stored: { [cellKey("a1", "s1")]: result({ version: 1 }) },
    drafts: { [cellKey("a1", "s1")]: { text: "18" }, [cellKey("a1", "s2")]: { text: "20" }, [cellKey("a1", "s3")]: { text: "99" }, [cellKey("a1", "s4")]: { text: "5" } },
    status: {},
  };
  const outcomes: ResultOutcome[] = [
    { studentId: "s1", outcome: "SAVED", result: result({ score: 18, version: 2 }) },
    { studentId: "s2", outcome: "UNCHANGED", result: result({ studentId: "s2", score: 20, version: 4 }) },
    { studentId: "s3", outcome: "REJECTED", code: "grading.score_out_of_range" },
    { studentId: "s4", outcome: "CONFLICT", result: result({ studentId: "s4", score: 7, version: 9 }) },
  ];

  it("stores saved and unchanged results and drops their drafts", () => {
    const next = applyOutcomes(state, "a1", outcomes);
    expect(next.stored[cellKey("a1", "s1")]?.version).toBe(2);
    expect(next.stored[cellKey("a1", "s2")]?.version).toBe(4);
    expect(next.drafts[cellKey("a1", "s1")]).toBeUndefined();
    expect(next.drafts[cellKey("a1", "s2")]).toBeUndefined();
    expect(next.status[cellKey("a1", "s1")]).toEqual({ kind: "saved" });
    expect(next.status[cellKey("a1", "s2")]).toEqual({ kind: "unchanged" });
  });

  it("keeps the draft of a refused or conflicting entry and remembers why", () => {
    const next = applyOutcomes(state, "a1", outcomes);
    expect(next.drafts[cellKey("a1", "s3")]).toEqual({ text: "99" });
    expect(next.status[cellKey("a1", "s3")]).toEqual({ kind: "rejected", code: "grading.score_out_of_range" });
    expect(next.drafts[cellKey("a1", "s4")]).toEqual({ text: "5" });
    expect(next.status[cellKey("a1", "s4")]?.kind).toBe("conflict");
    expect(tally(next.status)).toEqual({ saved: 1, unchanged: 1, conflicts: 1, rejected: 1 });
  });

  it("does not touch the input it was given", () => {
    applyOutcomes(state, "a1", outcomes);
    expect(Object.keys(state.status)).toHaveLength(0);
    expect(state.drafts[cellKey("a1", "s1")]).toEqual({ text: "18" });
  });

  it("keeps theirs: the other result becomes the stored one and the draft goes", () => {
    const next = keepTheirs(applyOutcomes(state, "a1", outcomes), cellKey("a1", "s4"));
    expect(next.stored[cellKey("a1", "s4")]?.score).toBe(7);
    expect(next.drafts[cellKey("a1", "s4")]).toBeUndefined();
    expect(next.status[cellKey("a1", "s4")]).toBeUndefined();
  });

  it("uses mine: the other result becomes the base (its version goes with the next save) and the draft stays", () => {
    const next = keepMine(applyOutcomes(state, "a1", outcomes), cellKey("a1", "s4"));
    expect(next.stored[cellKey("a1", "s4")]?.version).toBe(9);
    expect(next.drafts[cellKey("a1", "s4")]).toEqual({ text: "5" });
    expect(next.status[cellKey("a1", "s4")]).toBeUndefined();
    const built = buildEntry("s4", next.drafts[cellKey("a1", "s4")]!, next.stored[cellKey("a1", "s4")]);
    expect(built).toEqual({ ok: true, entry: { studentId: "s4", expectedVersion: 9, score: 5 } });
  });

  it("names the reason of a refusal by its code", () => {
    expect(rejectionKey("grading.score_out_of_range")).toBe("scoreOutOfRange");
    expect(rejectionKey("grading.score_invalid")).toBe("scoreInvalid");
    expect(rejectionKey("grading.student_not_in_class")).toBe("studentNotInClass");
    expect(rejectionKey("grading.result_invalid")).toBe("resultInvalid");
    expect(rejectionKey("grading.rubric_score_invalid")).toBe("rubricScoreInvalid");
    expect(rejectionKey("something.new")).toBe("other");
    expect(rejectionKey(undefined)).toBe("other");
    expect(statusOf({ outcome: "REJECTED", code: "x" })).toEqual({ kind: "rejected", code: "x" });
  });
});

describe("the current result of a cell", () => {
  it("is the one with the higher version", () => {
    expect(newer(result({ version: 2 }), result({ version: 3 }))?.version).toBe(3);
    expect(newer(result({ version: 5 }), result({ version: 3 }))?.version).toBe(5);
    expect(newer(undefined, result({ version: 1 }))?.version).toBe(1);
    expect(newer(undefined, undefined)).toBeUndefined();
  });
});
