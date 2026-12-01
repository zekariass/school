import { describe, expect, it } from 'vitest';

import { resolveConflict } from '@/lib/attendance/conflicts';
import { CLASS, SCHOOL, u } from '@/lib/sync/test-support';
import type { QueuedCheckin } from '@/lib/sync/types';

import { checkinAsAttendance } from './conflict';

const checkin = (overrides: Partial<QueuedCheckin> = {}): QueuedCheckin => ({
  type: 'ATTENDANCE_CHECKIN',
  opId: u(1),
  ownerId: 'teacher-1',
  schoolId: SCHOOL,
  classId: CLASS,
  baseVersion: null,
  createdAt: 100,
  attempts: 1,
  nextAttemptAt: 0,
  status: 'CONFLICT',
  payload: { date: '2026-12-01', slot: 'P2', subjectId: u(700), status: 'LATE', minutesLate: 9 },
  conflict: {
    sessionVersion: null,
    entries: [{ studentId: u(101), stored: { status: 'ABSENT', minutesLate: null, version: 3, recordedBy: u(5) }, submitted: { status: 'LATE', minutesLate: 9 } }],
  },
  ...overrides,
});

describe('a card scan that clashed is settled like a clash of the roll', () => {
  it('"use mine" sends a new ATTENDANCE_MARK that names the version just seen (and the subject of the period roll)', () => {
    const asRoll = checkinAsAttendance(checkin())!;
    const { resend, remaining } = resolveConflict(asRoll, [u(101)], 'use-mine', u(2));
    expect(remaining).toBeNull();
    expect(resend).toMatchObject({
      type: 'ATTENDANCE_MARK',
      opId: u(2),
      schoolId: SCHOOL,
      classId: CLASS,
      baseVersion: null,
      payload: { date: '2026-12-01', slot: 'P2', subjectId: u(700), records: [{ studentId: u(101), status: 'LATE', minutesLate: 9, expectedVersion: 3 }] },
    });
    // The card's token is never part of the resend.
    expect(JSON.stringify(resend)).not.toContain('token');
  });

  it('"keep theirs" sends nothing', () => {
    const asRoll = checkinAsAttendance(checkin())!;
    expect(resolveConflict(asRoll, [u(101)], 'keep-theirs', u(2))).toEqual({ remaining: null });
  });

  it('has nothing to settle without a clash', () => {
    const { conflict: _conflict, ...plain } = checkin();
    expect(checkinAsAttendance(plain as QueuedCheckin)).toBeNull();
  });
});
