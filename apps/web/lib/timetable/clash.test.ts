import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { clashCounts, clashesOfError, describeClashes, isClashCode, parseClashes } from "./clash";
import type { Entry } from "./queries";

const problem = (code: string, extra: object = {}) =>
  new ApiRequestError(409, { type: "about:blank", title: "t", status: 409, code, ...extra } as never);

describe("clashes of an answer", () => {
  it("reads the clashes of a 409 clash problem", () => {
    const error = problem("timetable.clash_teacher", { clashes: [{ kind: "TEACHER", entryId: "e1", teacherId: "t1" }, { kind: "ROOM", entryId: "e2" }] });
    expect(clashesOfError(error)).toEqual([
      { kind: "TEACHER", entryId: "e1", teacherId: "t1" },
      { kind: "ROOM", entryId: "e2" },
    ]);
  });

  it("answers nothing for another problem, another error or a race the index caught (no list)", () => {
    expect(clashesOfError(problem("timetable.version_not_draft", { clashes: [{ kind: "CLASS", entryId: "e" }] }))).toEqual([]);
    expect(clashesOfError(problem("timetable.clash_class"))).toEqual([]);
    expect(clashesOfError(new Error("x"))).toEqual([]);
    expect(clashesOfError(undefined)).toEqual([]);
  });

  it("drops entries of the wrong shape", () => {
    expect(parseClashes([{ kind: "BOGUS", entryId: "e" }, null, "x", { kind: "CLASS" }, { kind: "CLASS", entryId: "e", teacherId: 5 }])).toEqual([
      { kind: "CLASS", entryId: "e" },
    ]);
    expect(parseClashes("nope")).toEqual([]);
  });

  it("knows the three codes", () => {
    expect(isClashCode("timetable.clash_room")).toBe(true);
    expect(isClashCode("timetable.period_overlap")).toBe(false);
    expect(isClashCode(undefined)).toBe(false);
  });
});

describe("describing clashes", () => {
  const entry: Entry = { id: "e1", classId: "c1", subjectId: "s1", periodId: "p1", weekday: 2, versionId: "v", teachers: [], locked: false };

  it("attaches the lesson that is in the way", () => {
    const [view, missing] = describeClashes(
      [
        { kind: "CLASS", entryId: "e1" },
        { kind: "ROOM", entryId: "gone" },
      ],
      [entry],
    );
    expect(view?.entry).toBe(entry);
    expect(missing?.entry).toBeUndefined();
  });

  it("counts by kind", () => {
    expect(clashCounts([{ kind: "CLASS", entryId: "a" }, { kind: "TEACHER", entryId: "b" }, { kind: "TEACHER", entryId: "c" }])).toEqual({ CLASS: 1, TEACHER: 2, ROOM: 0 });
  });
});
