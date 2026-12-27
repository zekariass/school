import { formatEthiopianDate, instantToEthiopian } from '@school/calendar';
import { toDisplayCalendar } from '@school/validation/country';

import { usableZone } from '@/lib/calendar/zone';

/**
 * The award date of a certificate, drawn the way the school draws dates (docs/Certificate_Rules.md C6): in the **school's** time
 * zone and default calendar from the API's `school` block, never the phone's zone or the person's calendar choice. Only
 * `Intl.DateTimeFormat` with an explicit `timeZone` (as `lib/calendar/zone.ts`) and `@school/calendar` for the Ethiopian display.
 */

export interface DateLineInput {
  awardedAt: string;
  /** IANA zone of the school. */
  timeZone: string;
  /** `GREGORIAN` or `ETHIOPIAN` (the school's calendar); anything else is drawn Gregorian. */
  calendarCode: string;
  /** The certificate's language, which names the months. */
  language: string;
}

function gregorian(date: Date, language: string, zone: string): string {
  const options: Intl.DateTimeFormatOptions = { dateStyle: 'long', timeZone: zone };
  try {
    return new Intl.DateTimeFormat(language, options).format(date);
  } catch {
    // A language tag this runtime does not know: English month names, still in the school's zone.
    return new Intl.DateTimeFormat('en', options).format(date);
  }
}

/** The date alone ("12 December 2026"), or an empty string when the instant is not a date. */
export function awardDate({ awardedAt, timeZone, calendarCode, language }: DateLineInput): string {
  const date = new Date(awardedAt);
  if (Number.isNaN(date.getTime())) return '';
  const zone = usableZone(timeZone);
  if (toDisplayCalendar(calendarCode) === 'ethiopian') {
    return formatEthiopianDate(instantToEthiopian(date, zone), { language, style: 'long' });
  }
  return gregorian(date, language, zone);
}
