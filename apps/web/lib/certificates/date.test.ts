import { describe, expect, it } from "vitest";
import { formatAwardDate } from "./date";

describe("formatAwardDate", () => {
  // 21:30 UTC on 12 December is already the 13th in Addis Ababa (UTC+3) and still the 12th in Los Angeles.
  const instant = "2026-12-12T21:30:00Z";

  it("takes the day on the school's clock, never the browser's", () => {
    expect(formatAwardDate(instant, { language: "en", timeZone: "Africa/Addis_Ababa", calendarCode: "GREGORIAN" })).toBe("December 13, 2026");
    expect(formatAwardDate(instant, { language: "en", timeZone: "America/Los_Angeles", calendarCode: "GREGORIAN" })).toBe("December 12, 2026");
  });

  it("writes the month in the certificate's language", () => {
    const am = formatAwardDate(instant, { language: "am", timeZone: "Africa/Addis_Ababa", calendarCode: "GREGORIAN" });
    expect(am).toContain("2026");
    expect(am).not.toContain("December");
  });

  it("uses the Ethiopian calendar when the school's default is that one", () => {
    // 13 December 2026 (Gregorian) is Tahsas 4, 2019 (Ethiopian)
    expect(formatAwardDate(instant, { language: "en", timeZone: "Africa/Addis_Ababa", calendarCode: "ETHIOPIAN" })).toBe("Tahsas 4, 2019 E.C.");
    expect(formatAwardDate(instant, { language: "am", timeZone: "Africa/Addis_Ababa", calendarCode: "ethiopian" })).toBe("ታኅሣሥ 4 ቀን 2019 ዓ.ም.");
  });

  it("falls back to Gregorian for a calendar this app cannot draw", () => {
    expect(formatAwardDate(instant, { language: "en", timeZone: "UTC", calendarCode: "HIJRI" })).toBe("December 12, 2026");
  });

  it("survives an unknown language tag and an unreadable instant", () => {
    expect(formatAwardDate(instant, { language: "not a tag!", timeZone: "UTC", calendarCode: "GREGORIAN" })).toBe("December 12, 2026");
    expect(formatAwardDate("never", { language: "en", timeZone: "UTC", calendarCode: "GREGORIAN" })).toBe("");
  });
});
