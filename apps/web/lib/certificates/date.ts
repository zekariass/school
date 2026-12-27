import { formatEthiopianDate, instantToEthiopian } from "@school/calendar";
import { toDisplayCalendar } from "@school/validation/country";

export interface AwardDateOptions {
  /** The certificate's language: month names are written in it. */
  language: string;
  /** The school's IANA zone: the day an award falls on is the school's day, never the browser's. */
  timeZone: string;
  /** The school's default calendar (`GREGORIAN` or `ETHIOPIAN`); a code this app cannot draw is the Gregorian one. */
  calendarCode: string;
}

/**
 * The award date as a long date without a time ("12 December 2026", "ታኅሣሥ 3 ቀን 2019 ዓ.ም."), on the school's clock and in its
 * calendar. The browser's zone and the viewer's own calendar choice play no part: a certificate prints the same everywhere.
 * An empty string when the instant is not a date.
 */
export function formatAwardDate(instant: string | Date, { language, timeZone, calendarCode }: AwardDateOptions): string {
  const date = typeof instant === "string" ? new Date(instant) : instant;
  if (Number.isNaN(date.getTime())) return "";
  if (toDisplayCalendar(calendarCode) === "ethiopian") {
    return formatEthiopianDate(instantToEthiopian(date, timeZone), { language, style: "long" });
  }
  try {
    return new Intl.DateTimeFormat(language, { dateStyle: "long", timeZone }).format(date);
  } catch {
    // an unknown language tag or zone: the school's zone in English still beats the browser's
    try {
      return new Intl.DateTimeFormat("en", { dateStyle: "long", timeZone }).format(date);
    } catch {
      return new Intl.DateTimeFormat("en", { dateStyle: "long", timeZone: "UTC" }).format(date);
    }
  }
}
