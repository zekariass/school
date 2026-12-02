import { describe, expect, it } from "vitest";
import { allComplete, incompleteFirst, missingPeriods, rowIssues, summarizeCoverage } from "./coverage";
import type { ClassCoverage, CoverageRow } from "./queries";

const row = (over: Partial<CoverageRow>): CoverageRow => ({
  subjectId: "s",
  subjectName: "Maths",
  required: 5,
  placed: 5,
  maxPerDay: 2,
  busiestDay: 1,
  overMaxPerDay: false,
  doubleMissing: false,
  status: "COMPLETE",
  ...over,
});

const cls = (id: string, name: string, over: Partial<ClassCoverage> = {}): ClassCoverage => ({
  classId: id,
  className: name,
  complete: true,
  lessonsWithoutTeacher: 0,
  subjects: [row({})],
  ...over,
});

describe("coverage", () => {
  it("lists what is wrong with a subject from the API's flags", () => {
    expect(rowIssues(row({}))).toEqual([]);
    expect(rowIssues(row({ status: "SHORT", placed: 3, overMaxPerDay: true }))).toEqual(["SHORT", "OVER_MAX_PER_DAY"]);
    expect(rowIssues(row({ status: "EXTRA", required: 0, placed: 1, doubleMissing: true }))).toEqual(["EXTRA", "DOUBLE_MISSING"]);
  });

  it("counts the periods still to place and never goes below zero", () => {
    expect(missingPeriods({ required: 5, placed: 3 })).toBe(2);
    expect(missingPeriods({ required: 2, placed: 4 })).toBe(0);
  });

  it("summarises every class", () => {
    const rows = [
      cls("a", "5A"),
      cls("b", "5B", { complete: false, lessonsWithoutTeacher: 2, subjects: [row({ status: "SHORT", placed: 3 }), row({ status: "EXTRA", required: 0, placed: 1 })] }),
    ];
    expect(summarizeCoverage(rows)).toEqual({ classes: 2, complete: 1, incomplete: 1, shortSubjects: 1, extraSubjects: 1, lessonsWithoutTeacher: 2, periodsMissing: 2 });
    expect(summarizeCoverage([])).toEqual({ classes: 0, complete: 0, incomplete: 0, shortSubjects: 0, extraSubjects: 0, lessonsWithoutTeacher: 0, periodsMissing: 0 });
  });

  it("puts the classes that still need work first, then by name", () => {
    const rows = [cls("a", "5A"), cls("c", "6A", { complete: false }), cls("b", "4A", { complete: false })];
    expect(incompleteFirst(rows).map((r) => r.classId)).toEqual(["b", "c", "a"]);
    expect(rows[0]?.classId).toBe("a");
  });

  it("is ready only when there is a class and every class is complete", () => {
    expect(allComplete([])).toBe(false);
    expect(allComplete([cls("a", "5A")])).toBe(true);
    expect(allComplete([cls("a", "5A"), cls("b", "5B", { complete: false })])).toBe(false);
  });
});
