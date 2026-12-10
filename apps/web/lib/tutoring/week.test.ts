import { describe, expect, it } from "vitest";
import { addDays, civilMonthIn, dayIn, dayParts, formatClock, formatDayLong, groupByDay, previousStart, showsTutorZone, startOfDayIn, weekDays, weekLimits, weekWindow, zoneLabel } from "./week";

describe("days in a zone", () => {
  it("puts an instant on the civil day of the zone, not of UTC", () => {
    expect(dayIn("2026-12-10T22:30:00Z", "Africa/Nairobi")).toBe("2026-12-11");
    expect(dayIn("2026-12-10T22:30:00Z", "UTC")).toBe("2026-12-10");
    expect(dayIn("2026-12-10T02:30:00Z", "America/New_York")).toBe("2026-12-09");
  });

  it("finds where a zone's day starts, also across a daylight-saving change", () => {
    expect(startOfDayIn("2026-12-10", "Africa/Nairobi").toISOString()).toBe("2026-12-09T21:00:00.000Z");
    // Spring forward in New York on 8 March 2026: the day is 23 hours long.
    const start = startOfDayIn("2026-03-08", "America/New_York");
    const next = startOfDayIn("2026-03-09", "America/New_York");
    expect(start.toISOString()).toBe("2026-03-08T05:00:00.000Z");
    expect((next.getTime() - start.getTime()) / 3_600_000).toBe(23);
  });

  it("moves civil dates by whole days over month and year ends", () => {
    expect(addDays("2026-12-30", 3)).toBe("2027-01-02");
    expect(addDays("2026-03-01", -1)).toBe("2026-02-28");
    expect(weekDays("2026-12-10")).toEqual(["2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13", "2026-12-14", "2026-12-15", "2026-12-16"]);
  });
});

describe("the week window", () => {
  it("asks for seven days in the viewer's zone, within the 14 the API allows", () => {
    const { from, to } = weekWindow("2026-12-10", "Africa/Nairobi");
    expect(from).toBe("2026-12-09T21:00:00.000Z");
    expect((Date.parse(to) - Date.parse(from)) / 86_400_000).toBe(7);
  });

  it("never goes before today and never beyond the booking horizon", () => {
    expect(weekLimits("2026-12-10", "2026-12-10", 30)).toEqual({ canGoBack: false, canGoForward: true });
    expect(weekLimits("2026-12-17", "2026-12-10", 30)).toEqual({ canGoBack: true, canGoForward: true });
    expect(weekLimits("2027-01-07", "2026-12-10", 30).canGoForward).toBe(false);
    expect(weekLimits("2026-12-10", "2026-12-10", undefined).canGoForward).toBe(true);
    expect(previousStart("2026-12-13", "2026-12-10")).toBe("2026-12-10");
    expect(previousStart("2026-12-24", "2026-12-10")).toBe("2026-12-17");
  });
});

describe("slots by day", () => {
  it("groups by the viewer's day and keeps the API's slots, earliest first", () => {
    const slots = [
      { startsAt: "2026-12-10T21:30:00Z", endsAt: "2026-12-10T21:00:00Z" },
      { startsAt: "2026-12-10T08:00:00Z", endsAt: "2026-12-10T09:00:00Z" },
      { startsAt: "2026-12-11T08:00:00Z", endsAt: "2026-12-11T09:00:00Z" },
      { endsAt: "2026-12-11T09:00:00Z" },
    ];
    const days = groupByDay(slots, "Africa/Nairobi");
    // 21:30Z is already the next day in Nairobi.
    expect([...days.keys()].sort()).toEqual(["2026-12-10", "2026-12-11"]);
    expect(days.get("2026-12-11")?.map((s) => s.startsAt)).toEqual(["2026-12-10T21:30:00Z", "2026-12-11T08:00:00Z"]);
  });
});

describe("how times are written", () => {
  it("writes a clock time in the viewer's zone", () => {
    expect(formatClock("2026-12-10T12:30:00Z", "Africa/Nairobi", "en-GB")).toBe("15:30");
  });
  it("names the zone with its offset", () => {
    expect(zoneLabel("Africa/Nairobi", "2026-12-10T12:00:00Z", "en")).toBe("Africa/Nairobi (GMT+3)");
  });
  it("writes the weekday and number of a strip day", () => {
    expect(dayParts("2026-12-10", "en")).toEqual({ weekday: "Thu", number: "10" });
  });
  it("mentions the tutor's zone only when it differs", () => {
    expect(showsTutorZone("Africa/Nairobi", "Africa/Nairobi")).toBe(false);
    expect(showsTutorZone("Africa/Nairobi", "Europe/London")).toBe(true);
    expect(showsTutorZone("Africa/Nairobi", undefined)).toBe(false);
  });

  it("mentions it only when its clock differs at the time shown: another name with the same offset needs no second sentence", () => {
    const winter = "2026-12-10T12:00:00Z";
    expect(showsTutorZone("Africa/Nairobi", "Africa/Dar_es_Salaam", winter)).toBe(false);
    expect(showsTutorZone("Africa/Nairobi", "Europe/London", winter)).toBe(true);
    // London is an hour behind Lagos in winter and level with it in summer.
    expect(showsTutorZone("Europe/London", "Africa/Lagos", winter)).toBe(true);
    expect(showsTutorZone("Europe/London", "Africa/Lagos", "2026-07-10T12:00:00Z")).toBe(false);
  });

  it("names the offset of the day shown, so a week across a clock change says the right one", () => {
    expect(zoneLabel("Europe/London", "2026-03-28T12:00:00Z", "en")).toMatch(/GMT(\+0)?\)$/);
    expect(zoneLabel("Europe/London", "2026-03-30T12:00:00Z", "en")).toContain("GMT+1");
  });

  it("writes days in the person's display calendar, numbers too", () => {
    expect(dayParts("2026-12-10", "en", "ethiopian")).toEqual({ weekday: "Thu", number: "1" });
    expect(dayParts("2026-12-11", "en", "ethiopian").number).toBe("2");
    expect(formatDayLong("2026-12-10", "en", "ethiopian")).toContain("Tahsas 1");
    expect(formatDayLong("2026-12-10", "en", "gregorian")).toMatch(/December/);
  });

  it("takes this month from the person's zone, not the device's", () => {
    // 22:30 UTC on 31 December is already January in Nairobi.
    expect(civilMonthIn(Date.parse("2026-12-31T22:30:00Z"), "Africa/Nairobi")).toEqual({ year: 2027, month: 1 });
    expect(civilMonthIn(Date.parse("2026-12-31T22:30:00Z"), "UTC")).toEqual({ year: 2026, month: 12 });
  });
});
