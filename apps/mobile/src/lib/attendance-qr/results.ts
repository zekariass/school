import type { components } from '@school/api-client';

import { isUuid } from '@/lib/sync/types';

import type { OwnKey, ScanKey } from './labels';

/**
 * What a check-in answered, as plain data for the screens. The API answers every check-in with a `CheckinResult`: 200 with
 * ACCEPTED, 409 with the same body for every refusal that was logged. This file reads that body and maps each result to the
 * words the screen shows (catalog keys under `mobile.attendanceQr.*`), the tone (colour, sound, haptic) and what a screen may
 * say about the person.
 *
 * Two rules from the API that the screens keep:
 * - **A failed card scan deliberately says little.** The scanner is told the same for an unknown, expired, malformed and
 *   other-school card (`REJECTED_INVALID`); the app adds nothing to it (no "expired", no "wrong school").
 * - A name and a picture appear only when the API returned them (`person`), and only a first name.
 */

type CheckinResultBody = components['schemas']['CheckinResult'];

export type ResultCode = CheckinResultBody['result'];

export const RESULT_CODES: readonly ResultCode[] = [
  'ACCEPTED',
  'REJECTED_EXPIRED',
  'REJECTED_NOT_ENROLLED',
  'REJECTED_DUPLICATE',
  'REJECTED_REVOKED',
  'REJECTED_WINDOW',
  'REJECTED_CONFLICT',
  'REJECTED_INVALID',
];

export const isResultCode = (value: unknown): value is ResultCode => typeof value === 'string' && (RESULT_CODES as readonly string[]).includes(value);

/** The person a card belongs to, as far as the API said (first name and avatar only). */
export interface ScannedPerson {
  readonly firstName: string;
  readonly personId: string | null;
  readonly avatarMediaId: string | null;
  readonly avatarConfig: Record<string, unknown> | null;
}

export interface CheckinOutcome {
  readonly result: ResultCode;
  readonly status: 'PRESENT' | 'LATE' | null;
  readonly minutesLate: number | null;
  readonly person: ScannedPerson | null;
  /** The API's stable code and localized sentence (kept for a refusal this app has no words for). */
  readonly code: string | null;
  readonly detail: string | null;
}

function asRecord(value: unknown): Record<string, unknown> | null {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
}

export function readPerson(value: unknown): ScannedPerson | null {
  const person = asRecord(value);
  if (!person || typeof person.firstName !== 'string' || person.firstName.trim() === '') return null;
  const avatar = asRecord(person.avatar);
  return {
    firstName: person.firstName.trim(),
    personId: isUuid(person.personId) ? person.personId : null,
    avatarMediaId: avatar && typeof avatar.id === 'string' ? avatar.id : null,
    avatarConfig: asRecord(person.avatarConfig),
  };
}

/** Reads a `CheckinResult` body (the 200 answer, the 409 answer, or the `state` of a sync result). Null when it is not one. */
export function readCheckinBody(body: unknown): CheckinOutcome | null {
  const root = asRecord(body);
  if (!root || !isResultCode(root.result)) return null;
  return {
    result: root.result,
    status: root.status === 'LATE' ? 'LATE' : root.status === 'PRESENT' ? 'PRESENT' : null,
    minutesLate: typeof root.minutesLate === 'number' ? root.minutesLate : null,
    person: readPerson(root.person),
    code: typeof root.code === 'string' ? root.code : null,
    detail: typeof root.detail === 'string' && root.detail !== '' ? root.detail : null,
  };
}

/** How a screen colours and sounds a result. */
export type Tone = 'success' | 'late' | 'info' | 'warning' | 'error';

export interface OwnResultView {
  readonly tone: Tone;
  /** Catalog key (the part after `mobile.attendanceQr.`). */
  readonly key: OwnKey;
}

export interface ScanResultView {
  readonly tone: Tone;
  /** Catalog key (the part after `mobile.attendanceQr.`); the `...Named` ones take `{name}`. */
  readonly key: ScanKey;
}

/**
 * The student's own check-in (a class code or a staff code): what each result says to the person who scanned.
 * The wording is kind and short; nothing about other people is ever said.
 */
export function describeOwnCheckin(outcome: CheckinOutcome): OwnResultView {
  switch (outcome.result) {
    case 'ACCEPTED':
      return outcome.status === 'LATE' ? { tone: 'late', key: 'own.acceptedLate' } : { tone: 'success', key: 'own.accepted' };
    case 'REJECTED_DUPLICATE':
      return { tone: 'info', key: 'own.duplicate' };
    case 'REJECTED_EXPIRED':
      return { tone: 'warning', key: 'own.expired' };
    case 'REJECTED_NOT_ENROLLED':
      return { tone: 'error', key: 'own.notEnrolled' };
    case 'REJECTED_WINDOW':
      return { tone: 'warning', key: 'own.window' };
    case 'REJECTED_CONFLICT':
      return { tone: 'warning', key: 'own.conflict' };
    default:
      return { tone: 'error', key: 'own.other' };
  }
}

/**
 * A card scanned by a teacher or manager. `REJECTED_INVALID` and every other refusal that is not about a known person say
 * the same short thing; only a revoked card of this school adds that the person goes to the office (the API shows first
 * name and picture then, and the app adds no reason).
 */
export function describeCardScan(outcome: CheckinOutcome): ScanResultView {
  const named = outcome.person !== null;
  switch (outcome.result) {
    case 'ACCEPTED':
      return outcome.status === 'LATE'
        ? { tone: 'late', key: named ? 'scan.acceptedLateNamed' : 'scan.acceptedLate' }
        : { tone: 'success', key: named ? 'scan.acceptedNamed' : 'scan.accepted' };
    case 'REJECTED_DUPLICATE':
      return { tone: 'info', key: named ? 'scan.duplicateNamed' : 'scan.duplicate' };
    case 'REJECTED_CONFLICT':
      return { tone: 'warning', key: named ? 'scan.conflictNamed' : 'scan.conflict' };
    case 'REJECTED_NOT_ENROLLED':
      return { tone: 'warning', key: named ? 'scan.notEnrolledNamed' : 'scan.notEnrolled' };
    case 'REJECTED_WINDOW':
      return { tone: 'warning', key: 'scan.window' };
    case 'REJECTED_REVOKED':
      return { tone: 'error', key: named ? 'scan.revokedNamed' : 'scan.revoked' };
    default:
      // REJECTED_INVALID, and an expired card (answered as unknown to a card scanner): one short answer, no reason.
      return { tone: 'error', key: 'scan.invalid' };
  }
}

/**
 * The refusal of a queued scan, from the sync operation's problem code. The sync path answers a refusal with the API's
 * error code (not a `CheckinResult`), so the code decides the words; a code this app has no words for falls back to the
 * localized sentence the API sent.
 */
const PROBLEM_RESULT: Readonly<Record<string, ResultCode>> = {
  'attendance.checkin_code_expired': 'REJECTED_EXPIRED',
  'attendance.student_not_in_class': 'REJECTED_NOT_ENROLLED',
  'attendance.checkin_window_closed': 'REJECTED_WINDOW',
  'attendance.checkin_duplicate': 'REJECTED_DUPLICATE',
  'attendance.checkin_conflict': 'REJECTED_CONFLICT',
  'attendance.credential_revoked': 'REJECTED_REVOKED',
  'attendance.credential_invalid': 'REJECTED_INVALID',
};

export function resultOfProblem(code: string | null | undefined): ResultCode | null {
  return code ? (PROBLEM_RESULT[code] ?? null) : null;
}

/**
 * Whether an error from the API (thrown, not logged: it wrote nothing) is a rate limit, with the seconds to wait.
 * 429 `attendance.checkin_rate_limited` and `attendance.scan_rate_limited`.
 */
export function isRateLimited(status: number | undefined, code: string | undefined): boolean {
  return status === 429 || code === 'attendance.checkin_rate_limited' || code === 'attendance.scan_rate_limited';
}

/** Tones that deserve the "wrong" haptic and sound. */
export const isBad = (tone: Tone): boolean => tone === 'error' || tone === 'warning';
