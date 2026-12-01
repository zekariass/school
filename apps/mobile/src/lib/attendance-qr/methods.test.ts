import { describe, expect, it } from 'vitest';

import { NO_QR_METHODS, UNKNOWN_QR_METHODS, canScanStaffCards, canScanStaffCode, canScanStudentCards, canShowClassCode, canShowStaffCode, qrMethodsOf } from './methods';

describe('which QR entry points show', () => {
  it('shows only what the school has on (MANUAL needs no entry point)', () => {
    const off = qrMethodsOf({ methods: [], rotationSeconds: 30, staffAttendanceEnabled: false, staffLateAfterMinutes: 0 });
    expect(canShowClassCode(off)).toBe(false);
    expect(canScanStudentCards(off)).toBe(false);
    expect(canScanStaffCode(off)).toBe(false);
    expect(canShowStaffCode(off)).toBe(false);
    expect(canScanStaffCards(off)).toBe(false);

    const rotating = qrMethodsOf({ methods: ['QR_ROTATING'], staffAttendanceEnabled: false });
    expect(canShowClassCode(rotating)).toBe(true);
    expect(canScanStudentCards(rotating)).toBe(false);
    expect(canScanStaffCode(rotating)).toBe(false);

    const everything = qrMethodsOf({ methods: ['MANUAL', 'QR_ROTATING', 'QR_STATIC'], staffAttendanceEnabled: true });
    expect([canShowClassCode, canScanStudentCards, canScanStaffCode, canShowStaffCode, canScanStaffCards].map((check) => check(everything))).toEqual([true, true, true, true, true]);
  });

  it('staff entry points also need staff attendance on', () => {
    const noStaff = qrMethodsOf({ methods: ['QR_ROTATING', 'QR_STATIC'], staffAttendanceEnabled: false });
    expect(canScanStaffCode(noStaff)).toBe(false);
    expect(canScanStaffCards(noStaff)).toBe(false);
    expect(canShowClassCode(noStaff)).toBe(true);
  });

  it('while the answer is unknown only the offline-capable card scanner stays; a refusal means nothing is on', () => {
    expect(canScanStudentCards(UNKNOWN_QR_METHODS)).toBe(true);
    expect(canShowClassCode(UNKNOWN_QR_METHODS)).toBe(false);
    expect(canShowStaffCode(UNKNOWN_QR_METHODS)).toBe(false);
    expect(canScanStudentCards(NO_QR_METHODS)).toBe(false);
    expect(qrMethodsOf(undefined)).toBe(UNKNOWN_QR_METHODS);
  });
});
