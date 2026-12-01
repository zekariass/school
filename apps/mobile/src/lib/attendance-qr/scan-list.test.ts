import { describe, expect, it } from 'vitest';

import { CLASS, SCHOOL, u } from '@/lib/sync/test-support';
import type { QueuedCheckin, SyncEvent } from '@/lib/sync/types';

import { MAX_ENTRIES, addQueued, applyEvent, tally, viewOf, viewOfEvent, waitingCount } from './scan-list';

const item = (n: number, overrides: Partial<QueuedCheckin> = {}): QueuedCheckin => ({
  type: 'ATTENDANCE_CHECKIN',
  opId: u(n),
  ownerId: 'teacher-1',
  schoolId: SCHOOL,
  classId: CLASS,
  baseVersion: null,
  createdAt: 1_000,
  attempts: 1,
  nextAttemptAt: 0,
  status: 'PENDING',
  payload: { date: '2026-12-01', slot: 'DAY', status: 'PRESENT' },
  ...overrides,
});

const queued = (n: number) => ({ opId: u(n), scannedAt: 1_000 + n, status: 'PRESENT' as const, minutesLate: null });

const applied = (n: number, state: unknown, replayed = false): SyncEvent => ({ type: 'applied', item: item(n), replayed, version: null, state });
const abel = { firstName: 'Abel', personId: u(101), avatar: { id: 'media-1' } };

describe('the scanner list', () => {
  it('queues a scan once, newest first, and bounds the list', () => {
    let entries = addQueued([], queued(1));
    entries = addQueued(entries, queued(2));
    entries = addQueued(entries, queued(2));
    expect(entries.map((entry) => entry.opId)).toEqual([u(2), u(1)]);
    for (let n = 3; n < MAX_ENTRIES + 10; n++) entries = addQueued(entries, queued(n));
    expect(entries).toHaveLength(MAX_ENTRIES);
  });

  it('shows "saved on this phone" offline and "sending" online until the server answers', () => {
    const [entry] = addQueued([], queued(1));
    expect(viewOf(entry!, true)).toMatchObject({ tone: 'info', key: 'scan.queuedOffline' });
    expect(viewOf(entry!, false)).toMatchObject({ tone: 'info', key: 'scan.sending' });
    expect(waitingCount([entry!])).toBe(1);
  });

  it('an accepted scan shows the first name and picture the API returned, and nothing else about the child', () => {
    const entries = applyEvent(addQueued([], queued(1)), applied(1, { result: 'ACCEPTED', status: 'PRESENT', person: abel }));
    const view = viewOf(entries[0]!, false);
    expect(view).toMatchObject({ tone: 'success', key: 'scan.acceptedNamed', name: 'Abel' });
    expect(view.person).toMatchObject({ firstName: 'Abel', avatarMediaId: 'media-1' });
  });

  it('an accepted scan without a person says so without a name (the API decides what is shown)', () => {
    const entries = applyEvent(addQueued([], queued(1)), applied(1, { result: 'ACCEPTED', status: 'LATE' }));
    expect(viewOf(entries[0]!, false)).toMatchObject({ tone: 'late', key: 'scan.acceptedLate', name: null, person: null });
  });

  it('a duplicate (the same mark already stored, or a replayed send) reads as "already marked"', () => {
    const entries = applyEvent(addQueued([], queued(1)), applied(1, { result: 'REJECTED_DUPLICATE', person: abel }, true));
    expect(viewOf(entries[0]!, false)).toMatchObject({ tone: 'info', key: 'scan.duplicateNamed' });
  });

  it('a clash with a colleague\'s mark is a warning and stays for the teacher to decide', () => {
    const event: SyncEvent = {
      type: 'conflict',
      item: item(1, { status: 'CONFLICT' }),
      conflict: { sessionVersion: null, entries: [] },
      state: { result: 'REJECTED_CONFLICT', person: abel },
    };
    const entries = applyEvent(addQueued([], queued(1)), event);
    expect(viewOf(entries[0]!, false)).toMatchObject({ tone: 'warning', key: 'scan.conflictNamed', name: 'Abel' });
  });

  it('a revoked or invalid card is shown without detail, from the code of the refusal', () => {
    const reject = (code: string, detail = 'The API sentence.'): SyncEvent => ({ type: 'rejected', item: item(1, { status: 'REJECTED' }), problem: { status: 409, code, detail } });
    const revoked = applyEvent(addQueued([], queued(1)), reject('attendance.credential_revoked'));
    expect(viewOf(revoked[0]!, false)).toMatchObject({ tone: 'error', key: 'scan.revoked', name: null, person: null, detail: null });
    const invalid = applyEvent(addQueued([], queued(1)), reject('attendance.credential_invalid'));
    expect(viewOf(invalid[0]!, false)).toMatchObject({ tone: 'error', key: 'scan.invalid', detail: null });
  });

  it('a refusal the app has no words for shows the API\'s own sentence', () => {
    const event: SyncEvent = { type: 'rejected', item: item(1, { status: 'REJECTED' }), problem: { status: 403, code: 'attendance.checkin_not_allowed', detail: 'You may not scan for this class.' } };
    const entries = applyEvent(addQueued([], queued(1)), event);
    expect(viewOf(entries[0]!, false)).toMatchObject({ key: 'scan.refused', detail: 'You may not scan for this class.' });
  });

  it('a scan that expired or lost its token is told in its own words', () => {
    const expired = applyEvent(addQueued([], queued(1)), { type: 'expired', item: item(1, { status: 'EXPIRED' }) });
    expect(viewOf(expired[0]!, false).key).toBe('scan.expired');
    const lost = applyEvent(addQueued([], queued(1)), { type: 'rejected', item: item(1), problem: { status: 0, code: 'sync.scan_lost', detail: '' } });
    expect(viewOf(lost[0]!, false).key).toBe('scan.lost');
  });

  it('ignores events of other scans and of other operation types, and drops a discarded scan', () => {
    const entries = addQueued([], queued(1));
    expect(applyEvent(entries, applied(2, { result: 'ACCEPTED' }))).toEqual(entries);
    const award = { ...item(1), type: 'POINT_AWARD' } as unknown as QueuedCheckin;
    expect(applyEvent(entries, { type: 'applied', item: award, replayed: false, version: null, state: {} })).toEqual(entries);
    expect(applyEvent(entries, { type: 'discarded', item: item(1) })).toEqual([]);
  });

  it('tallies the session', () => {
    let entries = [1, 2, 3, 4, 5].reduce((list, n) => addQueued(list, queued(n)), [] as ReturnType<typeof addQueued>);
    entries = applyEvent(entries, applied(1, { result: 'ACCEPTED', status: 'PRESENT' }));
    entries = applyEvent(entries, applied(2, { result: 'ACCEPTED', status: 'LATE' }));
    entries = applyEvent(entries, applied(3, { result: 'REJECTED_DUPLICATE' }));
    entries = applyEvent(entries, { type: 'rejected', item: item(4), problem: { status: 409, code: 'attendance.credential_invalid', detail: '' } });
    expect(tally(entries)).toEqual({ here: 2, late: 1, problems: 1, waiting: 1 });
  });

  it('reads an event for the sound and haptic the moment it arrives, only for card scans', () => {
    expect(viewOfEvent(applied(1, { result: 'ACCEPTED', status: 'PRESENT' }))).toMatchObject({ tone: 'success' });
    const award = { ...item(1), type: 'POINT_AWARD' } as unknown as QueuedCheckin;
    expect(viewOfEvent({ type: 'applied', item: award, replayed: false, version: null, state: {} })).toBeNull();
  });
});
