import { describe, expect, it } from "vitest";
import { buildGrid, entryToRequest, filterEntries, gridWeekdays, isSameSlot, lessonsPerClass, movedRequest, sortedPeriods } from "./grid";
import type { BellPeriod, Entry } from "./queries";

const period = (id: string, periodNo: number, startsAt: string, kind: BellPeriod["kind"] = "LESSON"): BellPeriod => ({
  id,
  periodNo,
  kind,
  startsAt,
  endsAt: "09:00:00",
  labels: {},
});

const P1 = period("p1", 1, "08:00:00");
const BREAK = period("pb", 2, "08:45:00", "BREAK");
const P3 = period("p3", 3, "09:00:00");

const entry = (id: string, over: Partial<Entry> = {}): Entry => ({
  id,
  classId: "c1",
  subjectId: "s1",
  periodId: "p1",
  weekday: 1,
  versionId: "v",
  teachers: [{ teacherId: "t1", displayName: "T One", role: "LEAD" }],
  locked: false,
  ...over,
});

describe("the builder's grid", () => {
  it("orders the periods by start time and marks the ones that take lessons", () => {
    const rows = buildGrid([P3, BREAK, P1], [], [1, 2]);
    expect(rows.map((r) => r.period.id)).toEqual(["p1", "pb", "p3"]);
    expect(rows.map((r) => r.lesson)).toEqual([true, false, true]);
    expect(sortedPeriods([P3, P1]).map((p) => p.id)).toEqual(["p1", "p3"]);
  });

  it("puts each lesson in its weekday and period cell", () => {
    const a = entry("a", { weekday: 2, periodId: "p3" });
    const rows = buildGrid([P1, P3], [a], [1, 2, 3]);
    expect(rows[1]?.cells.map((c) => c.entries.map((e) => e.id))).toEqual([[], ["a"], []]);
    expect(rows[0]?.cells.every((c) => c.entries.length === 0)).toBe(true);
  });

  it("filters by class, teacher and room, and keeps everything without a filter", () => {
    const entries = [
      entry("a", { classId: "c1", roomId: "r1" }),
      entry("b", { classId: "c2", roomId: "r2", teachers: [{ teacherId: "t2", displayName: "T Two", role: "LEAD" }] }),
    ];
    expect(filterEntries(entries, { mode: "class", id: "c2" }).map((e) => e.id)).toEqual(["b"]);
    expect(filterEntries(entries, { mode: "teacher", id: "t1" }).map((e) => e.id)).toEqual(["a"]);
    expect(filterEntries(entries, { mode: "room", id: "r2" }).map((e) => e.id)).toEqual(["b"]);
    expect(filterEntries(entries, null)).toHaveLength(2);
    expect(filterEntries(entries, { mode: "class", id: "" })).toHaveLength(2);
  });

  it("shows the working week, and a weekend day only with a lesson or when asked", () => {
    expect(gridWeekdays([], false)).toEqual([1, 2, 3, 4, 5]);
    expect(gridWeekdays([entry("a", { weekday: 6 })], false)).toEqual([1, 2, 3, 4, 5, 6]);
    expect(gridWeekdays([], true)).toEqual([1, 2, 3, 4, 5, 6, 7]);
  });
});

describe("moving a lesson", () => {
  const e = entry("a", { roomId: "r1", teachers: [{ teacherId: "t1", displayName: "T One", role: "LEAD" }, { teacherId: "t2", displayName: "T Two", role: "CO" }] });

  it("keeps the subject, room and teachers and changes only the slot", () => {
    expect(movedRequest(e, 4, "p3")).toEqual({
      classId: "c1",
      subjectId: "s1",
      roomId: "r1",
      weekday: 4,
      periodId: "p3",
      teachers: [
        { teacherId: "t1", role: "LEAD" },
        { teacherId: "t2", role: "CO" },
      ],
    });
  });

  it("leaves the room out when the lesson has none", () => {
    expect(entryToRequest(entry("b"))).not.toHaveProperty("roomId");
  });

  it("knows a drop on its own cell", () => {
    expect(isSameSlot(e, 1, "p1")).toBe(true);
    expect(isSameSlot(e, 2, "p1")).toBe(false);
  });

  it("counts lessons per class", () => {
    expect(lessonsPerClass([entry("a"), entry("b"), entry("c", { classId: "c2" })]).get("c1")).toBe(2);
  });
});
