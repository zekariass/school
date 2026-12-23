import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { acknowledgementKey, clashCounts, clashesOfError, describeClashes, isClashCode, isUnavailableCode, parseClashes, parseUnavailable, unavailableOfError } from "./clash";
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

describe("teachers marked unavailable", () => {
  it("reads the slots of a 409 teacher_unavailable problem", () => {
    const error = problem("timetable.teacher_unavailable", { unavailable: [{ teacherId: "t1", weekday: 2, periodNo: 3 }, { teacherId: "t2", weekday: 4 }] });
    expect(unavailableOfError(error)).toEqual([
      { teacherId: "t1", weekday: 2, periodNo: 3 },
      { teacherId: "t2", weekday: 4 },
    ]);
  });

  it("answers nothing for another problem or another error, and drops entries of the wrong shape", () => {
    expect(unavailableOfError(problem("timetable.clash_class", { unavailable: [{ teacherId: "t1", weekday: 2 }] }))).toEqual([]);
    expect(unavailableOfError(problem("timetable.teacher_unavailable"))).toEqual([]);
    expect(unavailableOfError(new Error("x"))).toEqual([]);
    expect(parseUnavailable([{ teacherId: 5, weekday: 1 }, { teacherId: "t", weekday: "1" }, null, "x", { teacherId: "t", weekday: 1, periodNo: "2" }])).toEqual([{ teacherId: "t", weekday: 1 }]);
    expect(parseUnavailable("nope")).toEqual([]);
    expect(isUnavailableCode("timetable.teacher_unavailable")).toBe(true);
    expect(isUnavailableCode("timetable.clash_teacher")).toBe(false);
  });

  it("keys an acknowledgement by the day, the period and the teachers, whatever their order", () => {
    const form = { weekday: 2, periodId: "p1", teachers: [{ teacherId: "b" }, { teacherId: "a" }, { teacherId: "" }] };
    expect(acknowledgementKey(form)).toBe(acknowledgementKey({ ...form, teachers: [{ teacherId: "a" }, { teacherId: "b" }] }));
    expect(acknowledgementKey({ ...form, weekday: 3 })).not.toBe(acknowledgementKey(form));
    expect(acknowledgementKey({ ...form, periodId: "p2" })).not.toBe(acknowledgementKey(form));
    expect(acknowledgementKey({ ...form, teachers: [{ teacherId: "a" }] })).not.toBe(acknowledgementKey(form));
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
