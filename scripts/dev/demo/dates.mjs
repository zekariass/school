// Calendar helpers on plain `YYYY-MM-DD` strings and instants, in the school's own time zone.

/** `YYYY-MM-DD` of the instant in the zone. */
export function dateIn(zone, instant = new Date()) {
  const p = new Intl.DateTimeFormat('en-CA', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(instant);
  return p; // en-CA is YYYY-MM-DD
}

export function addDays(date, n) {
  const d = new Date(`${date}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

/** ISO weekday (1 = Monday ... 7 = Sunday) of a date string. */
export function weekdayOf(date) {
  const d = new Date(`${date}T12:00:00Z`).getUTCDay();
  return d === 0 ? 7 : d;
}

/** The first date on or after `from` that falls on ISO weekday `weekday`. */
export function nextWeekday(from, weekday) {
  let d = from;
  while (weekdayOf(d) !== weekday) d = addDays(d, 1);
  return d;
}

/**
 * The UTC instant of a wall-clock time (`YYYY-MM-DD`, `HH:mm`) in a zone. Works for any zone by asking Intl for the offset.
 */
export function instantAt(zone, date, time) {
  const guess = new Date(`${date}T${time}:00Z`);
  const parts = new Intl.DateTimeFormat('en-US', { timeZone: zone, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' }).formatToParts(guess);
  const get = (t) => Number(parts.find((x) => x.type === t).value);
  const asZone = Date.UTC(get('year'), get('month') - 1, get('day'), get('hour'), get('minute'), get('second'));
  const offset = asZone - guess.getTime();
  return new Date(guess.getTime() - offset).toISOString();
}
