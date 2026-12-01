import type { components } from "@school/api-client";

/**
 * The live list of a rotating-code session (who checked in), pure parts (M7e-b). The list is polled; the API answers
 * the whole list, oldest first, with removed entries marked. Names are children's (or staff members') data: memory only.
 */

export type LiveEntry = components["schemas"]["QrSessionEntry"];

/** Newest check-in first (what a teacher watching the projector wants to see), the id as a stable tie-break. */
export function newestFirst(entries: readonly LiveEntry[]): LiveEntry[] {
  return [...entries].sort((a, b) => {
    const diff = Date.parse(b.checkedInAt) - Date.parse(a.checkedInAt);
    if (diff !== 0 && Number.isFinite(diff)) return diff;
    return a.checkinId < b.checkinId ? -1 : a.checkinId > b.checkinId ? 1 : 0;
  });
}

/** The entries still on the roll. */
export const activeEntries = (entries: readonly LiveEntry[]): LiveEntry[] => entries.filter((e) => !e.removed);

/**
 * Merges the list in hand with a newer answer. The answer is authoritative for every field, with one exception: a
 * removal is permanent, so a poll that was already on its way when an entry was removed cannot bring it back. Entries the
 * answer does not mention stay (the API never drops one), so a partial answer cannot make a student vanish.
 */
export function mergeLive(held: readonly LiveEntry[], incoming: readonly LiveEntry[]): LiveEntry[] {
  const byId = new Map<string, LiveEntry>();
  for (const entry of held) byId.set(entry.checkinId, entry);
  for (const entry of incoming) {
    const before = byId.get(entry.checkinId);
    byId.set(entry.checkinId, before?.removed ? { ...entry, removed: true } : entry);
  }
  return newestFirst([...byId.values()]);
}

/** Entries that are on the roll in `next` and were not in `previous` (new check-ins, for the screen reader and the highlight). */
export function arrivals(previous: readonly LiveEntry[], next: readonly LiveEntry[]): LiveEntry[] {
  const known = new Set(previous.map((e) => e.checkinId));
  return activeEntries(next).filter((e) => !known.has(e.checkinId));
}

export interface LiveCounts {
  present: number;
  late: number;
  total: number;
}

export function liveCounts(entries: readonly LiveEntry[]): LiveCounts {
  let late = 0;
  let present = 0;
  for (const e of activeEntries(entries)) {
    if (e.status === "LATE") late++;
    else present++;
  }
  return { present, late, total: present + late };
}

/** A LATE entry gets the badge, with the minutes when the API gave them. */
export const isLate = (entry: Pick<LiveEntry, "status">): boolean => entry.status === "LATE";

/** The time of day of an instant in the school's zone ("08:03"), in the reader's language; an unusable instant is "". */
export function formatClockTime(instant: string, timeZone: string, locale: string): string {
  const date = new Date(instant);
  if (Number.isNaN(date.getTime())) return "";
  try {
    return new Intl.DateTimeFormat(locale, { timeZone, hour: "2-digit", minute: "2-digit" }).format(date);
  } catch {
    return new Intl.DateTimeFormat(locale, { timeZone: "UTC", hour: "2-digit", minute: "2-digit" }).format(date);
  }
}
