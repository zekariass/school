/** The time of day of an instant in a zone ("9:05 AM"); "" for an invalid instant. Never the date: it is the school's today. */
export function formatClock(instant: string | number | Date, locale: string, timeZone?: string): string {
  const date = instant instanceof Date ? instant : new Date(instant);
  if (Number.isNaN(date.getTime())) return '';
  try {
    return new Intl.DateTimeFormat(locale, { timeStyle: 'short', ...(timeZone ? { timeZone } : {}) }).format(date);
  } catch {
    return new Intl.DateTimeFormat(locale, { timeStyle: 'short' }).format(date);
  }
}

/** Whole minutes (at least 1) in a span of milliseconds, for "the codes run out in 2 min". */
export const wholeMinutes = (ms: number): number => Math.max(1, Math.ceil(ms / 60_000));
