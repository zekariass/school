/**
 * Query keys of report cards and transcripts: the list of a child's issued documents and a family's requests describe a child's
 * school record, so everything under this root is memory-only.
 */

export const REPORTCARDS_ROOT = 'reportcards';

/** A student reads their own (`studentId` absent), a guardian names the child. */
export const documentsKey = (schoolId: string, studentId: string | undefined) => [REPORTCARDS_ROOT, 'documents', schoolId, studentId ?? 'self'] as const;
export const requestsKey = (schoolId: string, studentId: string | undefined) => [REPORTCARDS_ROOT, 'requests', schoolId, studentId ?? 'self'] as const;

/**
 * Nothing of report cards is written to TanStack's persisted cache (SQLite). It lives in memory only and is dropped at sign-out;
 * opened without a connection, the screens say that they need one instead of showing anything old. A signed link to a PDF is
 * not a query at all (see `share.ts`).
 */
export function isPersistableReportcardsQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== REPORTCARDS_ROOT;
}

/** How long an unused list stays in memory (the app default is a day). */
export const REPORTCARDS_GC_MS = 3 * 60_000;
