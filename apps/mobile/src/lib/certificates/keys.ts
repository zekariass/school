/**
 * Query keys of badge certificates (D75). A certificate carries a child's name and the badge they earned, and a class sheet a
 * whole class: everything under this root is memory-only.
 */

export const CERTIFICATES_ROOT = 'certificates';

/** `language` is the one the person picked, or `null` for the API's own choice. */
export const certificateKey = (schoolId: string, studentId: string, badgeId: string, language: string | null) =>
  [CERTIFICATES_ROOT, 'one', schoolId, studentId, badgeId, language ?? 'default'] as const;
export const sheetKey = (schoolId: string, classId: string, badgeId: string, language: string | null) =>
  [CERTIFICATES_ROOT, 'sheet', schoolId, classId, badgeId, language ?? 'default'] as const;
export const badgesKey = (schoolId: string) => [CERTIFICATES_ROOT, 'badges', schoolId] as const;
/** The class overview's `canPrintCertificates` flag (the flag only: the totals are the points module's own query). */
export const classAccessKey = (schoolId: string, classId: string) => [CERTIFICATES_ROOT, 'class-access', schoolId, classId] as const;

/**
 * Nothing of the certificates is written to TanStack's persisted cache (SQLite): names, badges and the school's texts describe
 * children. It lives in memory only and is dropped at sign-out; opened without a connection, the screens say that they need one.
 * The signed links of the school's art are not queries at all (see `images.ts`).
 */
export function isPersistableCertificateQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== CERTIFICATES_ROOT;
}

/** How long an unused certificate stays in memory (the app default is a day). */
export const CERTIFICATES_GC_MS = 3 * 60_000;
