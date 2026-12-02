import { describe, expect, it } from "vitest";
import { isoWeekday, mondayOf, shiftWeek, startDate, weekdayName, weekWindow } from "./week";

describe("week windows", () => {
  it("numbers the weekdays from Monday", () => {
    expect(isoWeekday("2026-11-30")).toBe(1); // Monday
    expect(isoWeekday("2026-12-02")).toBe(3);
    expect(isoWeekday("2026-12-06")).toBe(7); // Sunday
    expect(isoWeekday("nonsense")).toBe(1);
  });

  it("finds the Monday and the Sunday of a week, across a month and a year", () => {
    expect(mondayOf("2026-12-06")).toBe("2026-11-30");
    expect(weekWindow("2026-12-02")).toEqual({ from: "2026-11-30", to: "2026-12-06" });
    expect(weekWindow("2027-01-01")).toEqual({ from: "2026-12-28", to: "2027-01-03" });
  });

  it("moves by whole weeks and always lands on a Monday", () => {
    expect(shiftWeek("2026-12-02", 1)).toBe("2026-12-07");
    expect(shiftWeek("2026-12-02", -2)).toBe("2026-11-16");
    expect(isoWeekday(shiftWeek("2026-03-29", 1))).toBe(1);
  });

  it("opens the requested date when it is real, else today in the school's zone", () => {
    const now = new Date("2026-12-02T23:30:00Z");
    expect(startDate("2026-12-10", "UTC", now)).toBe("2026-12-10");
    expect(startDate("2026-02-30", "UTC", now)).toBe("2026-12-02");
    expect(startDate(null, "Pacific/Auckland", now)).toBe("2026-12-03");
    expect(startDate(undefined, "America/Los_Angeles", now)).toBe("2026-12-02");
  });

  it("names the weekdays in the locale", () => {
    expect(weekdayName(1, "en")).toBe("Monday");
    expect(weekdayName(7, "en", "short")).toBe("Sun");
  });
});
