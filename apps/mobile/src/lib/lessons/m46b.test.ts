import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { showsTutorZone, zoneNote } from '@/lib/tutoring/week';

import { seatMediaFormat } from './classroom';
import { BOOKING_STATUSES, RECEIPT_FIELDS, canWatch, hasReceipt, isReceiptMissing, isReportableLesson, receiptFields, referenceOf, windowNeedsRefresh } from './rules';
import { DISPUTE_REASONS, FAMILY_CANCEL_REASONS, TUTOR_CANCEL_REASONS } from './types';

describe('the lesson reference (LSN-XXXX-XXXX)', () => {
  it('is shown only in that shape', () => {
    expect(referenceOf('LSN-AB12-CD34')).toBe('LSN-AB12-CD34');
    for (const bad of ['', undefined, 'lsn-ab12-cd34', 'LSN-AB1-CD34', 'LSN-AB12-CD345', 'LSN-AB12-CD3!', ' LSN-AB12-CD34', 'RCT-2026-1', 'LSN-AB12-CD34\nx']) expect(referenceOf(bad)).toBe('');
  });
});

describe('who may get a receipt or report a lesson', () => {
  it('offers both for any lesson that was paid, never for a hold or one that ran out', () => {
    for (const status of BOOKING_STATUSES) {
      const paid = status !== 'HELD' && status !== 'EXPIRED';
      expect(hasReceipt(status), status).toBe(paid);
      expect(isReportableLesson(status), status).toBe(paid);
    }
    expect(hasReceipt(undefined)).toBe(false);
  });

  it('tells a missing receipt (the lesson has no payment of its own) from any other 404', () => {
    const missing = new ApiRequestError(404, { type: 'x', title: 'T', status: 404, code: 'tutoring.receipt_not_found' } as never);
    const other = new ApiRequestError(404, { type: 'x', title: 'T', status: 404, code: 'tutoring.booking_not_found' } as never);
    expect(isReceiptMissing(missing)).toBe(true);
    expect(isReceiptMissing(other)).toBe(false);
    expect(isReceiptMissing(new Error('x'))).toBe(false);
  });
});

describe('the receipt\'s facts', () => {
  const full = { number: 'R-1', bookingReference: 'LSN-AB12-CD34', paidAt: '2027-06-01T10:00:00Z', providerCode: 'TELEBIRR', providerReference: 'PX1', refund: { status: 'RECORDED' as const } };

  it('are in the order a receipt is read, and all of them when the API sent all', () => {
    expect(receiptFields(full)).toEqual(['number', 'reference', 'service', 'tutor', 'when', 'length', 'amount', 'paid', 'provider', 'providerReference', 'status', 'refund']);
    expect(new Set(receiptFields(full))).toEqual(new Set(RECEIPT_FIELDS));
  });

  it('leave out what was not sent, and a reference of another shape', () => {
    expect(receiptFields({ bookingReference: 'junk' })).toEqual(['service', 'tutor', 'when', 'length', 'amount', 'status']);
    expect(receiptFields({ ...full, refund: undefined, providerCode: undefined, providerReference: undefined })).not.toContain('refund');
  });

  it('never include a field for the child or a contact', () => {
    expect(RECEIPT_FIELDS.join(',')).not.toMatch(/learner|child|student|phone|mail|name/i);
  });
});

describe('Watch follows canObserve, not a role', () => {
  it('needs the API\'s flag and an open window', () => {
    expect(canWatch({ capabilities: { canObserve: true } }, 'open')).toBe(true);
    expect(canWatch({ capabilities: { canObserve: true } }, 'later')).toBe(false);
    expect(canWatch({ capabilities: { canObserve: true } }, 'closed')).toBe(false);
    expect(canWatch({ capabilities: { canObserve: false } }, 'open')).toBe(false);
    expect(canWatch({ capabilities: {} }, 'open')).toBe(false);
    expect(canWatch({}, 'open')).toBe(false);
  });
});

describe('a lesson whose join window is about to open is read again', () => {
  const opens = Date.parse('2027-06-01T10:00:00Z');
  const lesson = { status: 'CONFIRMED' as const, endsAt: '2027-06-01T11:00:00Z', capabilities: { canJoin: false, joinOpensAt: '2027-06-01T10:00:00Z' } };

  it('from a minute before the window opens until the lesson ends', () => {
    expect(windowNeedsRefresh(lesson, opens - 120_000)).toBe(false);
    expect(windowNeedsRefresh(lesson, opens - 60_000)).toBe(true);
    expect(windowNeedsRefresh(lesson, opens + 60_000)).toBe(true);
    expect(windowNeedsRefresh(lesson, Date.parse(lesson.endsAt))).toBe(false);
  });

  it('never once the API says the person can join, nor for a lesson that is not paid and live', () => {
    expect(windowNeedsRefresh({ ...lesson, capabilities: { canJoin: true, joinOpensAt: lesson.capabilities.joinOpensAt } }, opens)).toBe(false);
    expect(windowNeedsRefresh({ ...lesson, capabilities: {} }, opens)).toBe(false);
    expect(windowNeedsRefresh({ ...lesson, status: 'HELD' }, opens)).toBe(false);
    expect(windowNeedsRefresh({ ...lesson, status: 'CANCELLED' }, opens)).toBe(false);
    expect(windowNeedsRefresh({ ...lesson, status: 'COMPLETED' }, opens)).toBe(false);
  });
});

describe('the room\'s kind comes from the join answer', () => {
  it('prefers the join answer\'s mediaFormat, then the booking\'s', () => {
    expect(seatMediaFormat('AUDIO', 'VIDEO')).toBe('AUDIO');
    expect(seatMediaFormat('VIDEO', 'AUDIO')).toBe('VIDEO');
    expect(seatMediaFormat(undefined, 'AUDIO')).toBe('AUDIO');
    expect(seatMediaFormat('SOMETHING', 'AUDIO')).toBe('AUDIO');
    expect(seatMediaFormat(undefined, undefined)).toBeUndefined();
    expect(seatMediaFormat('x', 'y')).toBeUndefined();
  });
});

describe('the closed reason lists', () => {
  it('stay as the API\'s per-role enums (the compile-time proof is in types.ts)', () => {
    expect([...FAMILY_CANCEL_REASONS]).toEqual(['SCHEDULE_CHANGE', 'NO_LONGER_NEEDED', 'LEARNER_UNWELL', 'TECHNICAL_PROBLEM', 'OTHER']);
    expect([...TUTOR_CANCEL_REASONS]).toEqual(['TUTOR_UNAVAILABLE', 'TECHNICAL_PROBLEM', 'OTHER']);
    expect([...DISPUTE_REASONS]).toEqual(['TUTOR_ABSENT', 'LESSON_CUT_SHORT', 'TECHNICAL_PROBLEM', 'NOT_AS_DESCRIBED', 'CONDUCT', 'OTHER']);
  });
});

describe('the tutor\'s zone on the confirm screen', () => {
  const at = Date.parse('2027-06-02T13:00:00Z');

  it('is named only when its clock differs from the one of the person at that moment', () => {
    expect(showsTutorZone('Africa/Nairobi', 'Europe/London', at)).toBe(true);
    expect(showsTutorZone('Africa/Nairobi', 'Africa/Nairobi', at)).toBe(false);
    expect(showsTutorZone('Africa/Nairobi', undefined, at)).toBe(false);
    // Two names for the same clock at that moment are not a difference worth a line.
    expect(showsTutorZone('Europe/London', 'Africa/Abidjan', Date.parse('2027-12-02T13:00:00Z'))).toBe(false);
  });

  it('names the zone with its offset', () => {
    expect(zoneNote('Africa/Nairobi', at)).toContain('Nairobi');
  });
});
