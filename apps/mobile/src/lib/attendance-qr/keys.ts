/**
 * Query keys of the QR check-in (M7e). Everything under this root is memory-only: a session's live list names children (and
 * staff), and nothing of it may reach TanStack's persisted cache (SQLite).
 *
 * **Secrets never appear in a key or in a query's data.** A rotating code, the payload of its QR and a card's token are held
 * by the one screen that needs them (`CodeBank` in the display's state, the scanner's own state) and are never passed to
 * `useQuery`/`setQueryData`; keys carry ids only (school, class, session).
 */

export const ATTENDANCE_QR_ROOT = 'attendance-qr';

/** How long an unused answer stays in memory (the app default is a day). */
export const ATTENDANCE_QR_GC_MS = 3 * 60_000;

/** The methods the school has on (`GET /attendance/methods`): school configuration, not personal, but kept with the rest. */
export const methodsKey = (schoolId: string) => [ATTENDANCE_QR_ROOT, 'methods', schoolId] as const;
/** A session and its live list. */
export const sessionKey = (schoolId: string, sessionId: string) => [ATTENDANCE_QR_ROOT, 'session', schoolId, sessionId] as const;

/** Nothing of the QR check-in is persisted. */
export function isPersistableAttendanceQrQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== ATTENDANCE_QR_ROOT;
}
