import { describe, expect, it } from 'vitest';

import { acceptedCount, isSessionOpen, newestFirst, openClassRequest, openFailure, openStaffRequest, removeFailure, type QrSessionEntry } from './session-model';

const SUBJECT = '44444444-4444-4444-8444-444444444444';

describe('openClassRequest', () => {
  it('names a subject only for a period slot, and "late after" only when set', () => {
    expect(openClassRequest({ slot: 'DAY', subjectId: SUBJECT, durationMinutes: 15, lateAfterMinutes: 0 })).toEqual({ slot: 'DAY', durationMinutes: 15 });
    expect(openClassRequest({ slot: 'P2', subjectId: SUBJECT, durationMinutes: 30, lateAfterMinutes: 10 })).toEqual({ slot: 'P2', subjectId: SUBJECT, durationMinutes: 30, lateAfterMinutes: 10 });
    expect(openClassRequest({ slot: 'P2', subjectId: null, durationMinutes: 5, lateAfterMinutes: 0 })).toEqual({ slot: 'P2', durationMinutes: 5 });
  });

  it('keeps the numbers inside what the API accepts and never sends a location', () => {
    const request = openClassRequest({ slot: 'DAY', subjectId: null, durationMinutes: 999, lateAfterMinutes: 9999 });
    expect(request.durationMinutes).toBe(120);
    expect(request.lateAfterMinutes).toBe(600);
    expect(Object.keys(openClassRequest({ slot: 'AM', subjectId: null, durationMinutes: 0, lateAfterMinutes: 0 })).sort()).toEqual(['durationMinutes', 'slot']);
  });
});

describe('openStaffRequest', () => {
  it('omits the campus for the whole school and "late after" for the school setting', () => {
    expect(openStaffRequest({ campusId: null, durationMinutes: 60, lateAfterMinutes: null })).toEqual({ durationMinutes: 60 });
    const campus = '55555555-5555-4555-8555-555555555555';
    expect(openStaffRequest({ campusId: campus, durationMinutes: 600, lateAfterMinutes: 0 })).toEqual({ campusId: campus, durationMinutes: 480, lateAfterMinutes: 0 });
    expect(openStaffRequest({ campusId: 'not-an-id', durationMinutes: 30, lateAfterMinutes: null })).toEqual({ durationMinutes: 30 });
  });
});

describe('the session and its live list', () => {
  const entry = (n: number, extra: Partial<QrSessionEntry> = {}): QrSessionEntry => ({
    checkinId: `c${n}`,
    personId: `p${n}`,
    displayName: `Student ${n}`,
    status: 'PRESENT',
    checkedInAt: new Date(Date.UTC(2026, 11, 1, 8, n)).toISOString(),
    ...extra,
  });

  it('is open until closed or past its time', () => {
    const base = { open: true, status: 'OPEN', closesAt: new Date(Date.UTC(2026, 11, 1, 9)).toISOString() };
    expect(isSessionOpen(base, Date.UTC(2026, 11, 1, 8))).toBe(true);
    expect(isSessionOpen(base, Date.UTC(2026, 11, 1, 9))).toBe(false);
    expect(isSessionOpen({ ...base, status: 'CLOSED' }, Date.UTC(2026, 11, 1, 8))).toBe(false);
    expect(isSessionOpen({ ...base, open: false }, Date.UTC(2026, 11, 1, 8))).toBe(false);
  });

  it('counts the accepted ones and lists the newest first, removed entries kept (struck out on screen)', () => {
    const entries = [entry(1), entry(2, { removed: true }), entry(3, { status: 'LATE', minutesLate: 6 })];
    expect(acceptedCount(entries)).toBe(2);
    expect(newestFirst(entries).map((e) => e.checkinId)).toEqual(['c3', 'c2', 'c1']);
  });

  it('says why removing an entry failed (409: somebody changed the mark; 404: already gone)', () => {
    expect(removeFailure(409, 'attendance.checkin_changed')).toBe('changed');
    expect(removeFailure(409, undefined)).toBe('changed');
    expect(removeFailure(404, 'attendance.checkin_not_found')).toBe('gone');
    expect(removeFailure(500, undefined)).toBe('other');
    expect(removeFailure(undefined, undefined)).toBe('other');
  });

  it('says why a code could not be opened', () => {
    expect(openFailure(409, 'attendance.session_locked')).toBe('locked');
    expect(openFailure(403, 'attendance.method_disabled')).toBe('methodOff');
    expect(openFailure(403, 'attendance.school_not_active')).toBe('schoolNotActive');
    expect(openFailure(409, 'attendance.qr_session_closed')).toBe('closed');
    expect(openFailure(403, 'authz.forbidden')).toBe('forbidden');
    expect(openFailure(404, undefined)).toBe('forbidden');
    expect(openFailure(undefined, undefined)).toBe('other');
  });
});
