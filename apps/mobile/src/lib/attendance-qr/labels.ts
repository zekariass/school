/**
 * The catalog keys (after `mobile.attendanceQr.`) that results are described with. They are typed as unions so that a
 * `t(`mobile.attendanceQr.${key}`)` is checked against the catalog at compile time, and `catalog.test.ts` checks every one of
 * them exists in English and Amharic with the same placeholders.
 */

/** What a teacher's or manager's card scan says. */
export const SCAN_KEYS = [
  'scan.accepted',
  'scan.acceptedNamed',
  'scan.acceptedLate',
  'scan.acceptedLateNamed',
  'scan.duplicate',
  'scan.duplicateNamed',
  'scan.conflict',
  'scan.conflictNamed',
  'scan.notEnrolled',
  'scan.notEnrolledNamed',
  'scan.window',
  'scan.revoked',
  'scan.revokedNamed',
  'scan.invalid',
  'scan.queuedOffline',
  'scan.sending',
  'scan.expired',
  'scan.lost',
  'scan.refused',
  'scan.notACard',
  'scan.unknown',
  'scan.full',
  'scan.notSaved',
] as const;
export type ScanKey = (typeof SCAN_KEYS)[number];

/** What a student's or staff member's own check-in says. */
export const OWN_KEYS = [
  'own.accepted',
  'own.acceptedLate',
  'own.duplicate',
  'own.expired',
  'own.notEnrolled',
  'own.window',
  'own.conflict',
  'own.other',
  'own.notAllowed',
  'own.methodOff',
  'own.schoolNotActive',
  'own.notFound',
  'own.failed',
  'own.rateLimited',
  'own.offline',
  'own.notACode',
] as const;
export type OwnKey = (typeof OWN_KEYS)[number];
