import { describe, expect, it } from "vitest";
import { canChangeOn, changedCount, dayColumns, hhmm, isChanged, periodLabel, sortLessons, teacherNames, timeLabel, zoneDiffers } from "./lessons";
import type { Lesson } from "./queries";

function lesson(over: Partial<Lesson>): Lesson {
  return {
    classId: "c1",
    className: "5A",
    date: "2026-12-02",
    endAt: "2026-12-02T08:45:00Z",
    endsAt: "08:45:00",
    entryId: "e1",
    id: "e1@2026-12-02",
    periodId: "p1",
    periodLabels: {},
    periodNo: 1,
    startAt: "2026-12-02T08:00:00Z",
    startsAt: "08:00:00",
    status: "SCHEDULED",
    subjectId: "s1",
    subjectName: "Maths",
    teachers: [],
    timeZone: "Europe/Berlin",
    versionId: "v1",
    weekday: 3,
    ...over,
  };
}

describe("lesson times", () => {
  it("cuts the seconds and joins start and end", () => {
    expect(hhmm("08:00:00")).toBe("08:00");
    expect(hhmm("08:00")).toBe("08:00");
    expect(timeLabel(lesson({ startsAt: "13:05:00", endsAt: "13:50:00" }))).toBe("13:05–13:50");
  });

  it("names the zone only when the lesson's zone is not the page's", () => {
    expect(zoneDiffers("Europe/Berlin", "Europe/Berlin")).toBe(false);
    expect(zoneDiffers("Europe/Berlin", "UTC")).toBe(true);
    expect(zoneDiffers("Europe/Berlin", undefined)).toBe(false);
  });
});

describe("period labels", () => {
  it("prefers the viewer's language, then its base language, then any label the school wrote", () => {
    expect(periodLabel({ en: "Break", fr: "Pause" }, "fr")).toBe("Pause");
    expect(periodLabel({ en: "Break", fr: "Pause" }, "fr-CA")).toBe("Pause");
    expect(periodLabel({ fr: "Pause" }, "en")).toBe("Pause");
    expect(periodLabel({}, "en")).toBeNull();
    expect(periodLabel({ en: "  " }, "en")).toBeNull();
    expect(periodLabel(undefined, "en")).toBeNull();
  });
});

describe("days of a week", () => {
  const monday = lesson({ id: "m", date: "2026-11-30", startsAt: "09:00:00", periodNo: 2, className: "5B" });
  const mondayEarly = lesson({ id: "m0", date: "2026-11-30", startsAt: "08:00:00", periodNo: 1, className: "5A" });
  const saturday = lesson({ id: "s", date: "2026-12-05", weekday: 6 });

  it("lists Monday to Friday always and the weekend only with lessons, in reading order", () => {
    const days = dayColumns("2026-11-30", "2026-12-06", [monday, mondayEarly]);
    expect(days.map((d) => d.date)).toEqual(["2026-11-30", "2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04"]);
    expect(days[0]?.lessons.map((l) => l.id)).toEqual(["m0", "m"]);
    expect(days[1]?.lessons).toEqual([]);
  });

  it("shows a weekend day that holds a lesson", () => {
    const days = dayColumns("2026-11-30", "2026-12-06", [saturday]);
    expect(days.map((d) => d.weekday)).toEqual([1, 2, 3, 4, 5, 6]);
  });

  it("sorts by start, period, class and then id", () => {
    const a = lesson({ id: "a", startsAt: "08:00:00", className: "5B" });
    const b = lesson({ id: "b", startsAt: "08:00:00", className: "5A" });
    expect(sortLessons([a, b]).map((l) => l.id)).toEqual(["b", "a"]);
  });
});

describe("changes", () => {
  it("knows a changed lesson and counts them", () => {
    expect(isChanged(lesson({ status: "CANCELLED" }))).toBe(true);
    expect(isChanged(lesson({}))).toBe(false);
    expect(changedCount([lesson({}), lesson({ status: "ROOM_CHANGED" }), lesson({ status: "SUBSTITUTED" })])).toBe(2);
  });

  it("shows the substitute instead of the timetable's teachers, lead first otherwise", () => {
    const teachers = [
      { teacherId: "t2", displayName: "Co Teacher", role: "CO" as const },
      { teacherId: "t1", displayName: "Lead Teacher", role: "LEAD" as const },
    ];
    expect(teacherNames(lesson({ teachers }))).toEqual(["Lead Teacher", "Co Teacher"]);
    expect(teacherNames(lesson({ teachers, status: "SUBSTITUTED", substituteName: "Sub Teacher" }))).toEqual(["Sub Teacher"]);
    expect(teacherNames(lesson({ teachers, status: "SUBSTITUTED" }))).toEqual(["Lead Teacher", "Co Teacher"]);
  });

  it("offers a change only from today on", () => {
    expect(canChangeOn("2026-12-02", "2026-12-02")).toBe(true);
    expect(canChangeOn("2026-12-01", "2026-12-02")).toBe(false);
  });
});
