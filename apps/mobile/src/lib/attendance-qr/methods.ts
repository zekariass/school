import type { components } from '@school/api-client';

/**
 * `GET /attendance/methods`: which QR methods a school has on. Entry points for a method that is off are hidden (the API
 * refuses them anyway with 403 `attendance.method_disabled`); **MANUAL always works** and needs no entry point here.
 *
 * "Off" is only what the API said. While the answer is not known (loading, or no connection) the one entry point that must
 * work without a network, the card scanner (scans are queued), stays visible; the ones that need the network to start
 * (a class code, a staff code) wait for the answer.
 */

export type CheckinMethodsAnswer = components['schemas']['CheckinMethods'];

export interface QrMethods {
  /** The API answered (or refused): the flags below are its word. False: not known yet. */
  readonly known: boolean;
  /** A teacher shows a rotating class code; students and staff scan it. */
  readonly rotating: boolean;
  /** A teacher scans student cards; a manager scans staff cards. */
  readonly staticCards: boolean;
  /** `attendance.staff.enabled`: staff codes and staff cards only exist with it. */
  readonly staff: boolean;
}

export const UNKNOWN_QR_METHODS: QrMethods = { known: false, rotating: false, staticCards: false, staff: false };
/** The API refused the question (attendance is off for the school, or the person cannot see it): nothing is on. */
export const NO_QR_METHODS: QrMethods = { known: true, rotating: false, staticCards: false, staff: false };

export function qrMethodsOf(answer: CheckinMethodsAnswer | undefined): QrMethods {
  if (!answer) return UNKNOWN_QR_METHODS;
  const methods = Array.isArray(answer.methods) ? answer.methods : [];
  return {
    known: true,
    rotating: methods.includes('QR_ROTATING'),
    staticCards: methods.includes('QR_STATIC'),
    staff: answer.staffAttendanceEnabled === true,
  };
}

/** The teacher's "Show class code". */
export const canShowClassCode = (methods: QrMethods): boolean => methods.rotating;
/** The teacher's "Scan student cards": offline-capable, so it shows while the answer is unknown. */
export const canScanStudentCards = (methods: QrMethods): boolean => methods.staticCards || !methods.known;
/** A staff member's "Scan the staff code". */
export const canScanStaffCode = (methods: QrMethods): boolean => methods.rotating && methods.staff;
/** A manager's "Show staff code". */
export const canShowStaffCode = (methods: QrMethods): boolean => methods.rotating && methods.staff;
/** A manager's "Scan staff cards" (online only). */
export const canScanStaffCards = (methods: QrMethods): boolean => methods.staticCards && methods.staff;
