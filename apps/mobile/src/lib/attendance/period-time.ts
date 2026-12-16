/**
 * The times of a lesson, in the zone of its school (never the phone's): `Intl.DateTimeFormat` with an explicit `timeZone`,
 * which Hermes supports. An instant that is not one gives "".
 */
export function formatTimeIn(instant: string, timeZone: string, locale: string): string {
  const date = new Date(instant);
  if (Number.isNaN(date.getTime())) return '';
  try {
    return new Intl.DateTimeFormat(locale, { timeStyle: 'short', timeZone }).format(date);
  } catch {
    // An unknown zone or locale: better the plain UTC time than nothing.
    return date.toISOString().slice(11, 16);
  }
}

/** "08:00 – 08:45". */
export function formatTimes(startsAt: string, endsAt: string, timeZone: string, locale: string): string {
  const from = formatTimeIn(startsAt, timeZone, locale);
  const to = formatTimeIn(endsAt, timeZone, locale);
  return from && to ? `${from} – ${to}` : '';
}
