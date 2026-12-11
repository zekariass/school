import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import {
  CANCEL_CODES,
  DISPUTE_NOTE_MAX,
  HOLD_CHECK_MS,
  HOLD_REFRESH_MS,
  LAST_MINUTE_MS,
  MAX_PAGES,
  bookingParams,
  cancelIsFree,
  confirmStateAfter,
  defaultLearnerId,
  disputeWindowOpen,
  entrySign,
  formatCountdown,
  holdProblemOf,
  holdRemainingMs,
  isRealtimeKitProvider,
  isSimulatedProvider,
  joinProblemOf,
  joinStateOf,
  knownAgeBand,
  knownCancelCode,
  knownCancelledBy,
  knownEntryType,
  knownOutcome,
  knownStatus,
  learnerFilterOptions,
  nextPage,
  parseBookingParams,
  payStepOf,
  refundLineOf,
  sendsBackToTimes,
  statusTone,
  walletIsEmpty,
} from './rules';
import { DISPUTE_REASONS, FAMILY_CANCEL_REASONS, TUTOR_CANCEL_REASONS } from './types';

const T = '5b6e7f2a-0000-4000-8000-000000000001';
const S = '5b6e7f2a-0000-4000-8000-000000000002';

const problem = (status: number, code: string) => new ApiRequestError(status, { type: 'about:blank', title: 't', status, detail: 'd', code } as never);

describe('the confirm screen route', () => {
  const link = { tutorId: T, serviceId: S, startsAt: '2030-01-02T10:00:00.000Z', durationMinutes: 45 };

  it('holds two ids, an instant and a length, and nothing else', () => {
    const params = bookingParams(link);
    expect(Object.keys(params).sort()).toEqual(['minutes', 'serviceId', 'start', 'tutorId']);
    expect(parseBookingParams(params)).toEqual(link);
  });

  it('is read back as an instant in UTC', () => {
    expect(parseBookingParams({ tutorId: T, serviceId: S, start: '2030-01-02T13:00:00+03:00', minutes: '45' })?.startsAt).toBe('2030-01-02T10:00:00.000Z');
  });

  it.each([
    ['a tutor that is not an id', { tutorId: 'Tom', serviceId: S, start: link.startsAt, minutes: '45' }],
    ['a service that is not an id', { tutorId: T, serviceId: 'x', start: link.startsAt, minutes: '45' }],
    ['no start', { tutorId: T, serviceId: S, minutes: '45' }],
    ['a start that is not an instant', { tutorId: T, serviceId: S, start: 'tomorrow', minutes: '45' }],
    ['a date without a time', { tutorId: T, serviceId: S, start: '2030-01-02', minutes: '45' }],
    ['minutes that are not a number', { tutorId: T, serviceId: S, start: link.startsAt, minutes: '4x' }],
    ['a length of zero', { tutorId: T, serviceId: S, start: link.startsAt, minutes: '0' }],
    ['a length over eight hours', { tutorId: T, serviceId: S, start: link.startsAt, minutes: '481' }],
    ['nothing', {}],
  ])('refuses %s', (_name, input) => {
    expect(parseBookingParams(input)).toBeNull();
  });
});

describe('how the hold is refused', () => {
  it.each([
    ['tutoring.family_notice_required', 409, 'notice'],
    ['tutoring.slot_taken', 409, 'slotTaken'],
    ['tutoring.learner_busy', 409, 'learnerBusy'],
    ['tutoring.too_many_holds', 409, 'tooManyHolds'],
    ['tutoring.slot_not_offered', 422, 'slotNotOffered'],
    ['tutoring.learner_not_eligible', 422, 'notEligible'],
    ['tutoring.service_not_bookable', 422, 'notBookable'],
    ['tutoring.payments_disabled', 409, 'paymentsDisabled'],
    ['something.else', 500, 'other'],
  ])('%s is %s', (code, status, expected) => {
    expect(holdProblemOf(problem(status, code))).toBe(expected);
  });

  it('reads a 429 as rate limited whatever its code, and anything else as other', () => {
    expect(holdProblemOf(problem(429, 'tutoring.rate_limited'))).toBe('rateLimited');
    expect(holdProblemOf(new Error('x'))).toBe('other');
    expect(holdProblemOf(new ApiRequestError(undefined))).toBe('other');
  });

  it('sends the person back to the times for a taken, a not offered and an unbookable slot only', () => {
    expect(sendsBackToTimes('slotTaken')).toBe(true);
    expect(sendsBackToTimes('slotNotOffered')).toBe(true);
    expect(sendsBackToTimes('notBookable')).toBe(true);
    expect(sendsBackToTimes('notice')).toBe(false);
    expect(sendsBackToTimes('rateLimited')).toBe(false);
  });

  it('moves the confirm screen: notice, back to the times, held, or stay on the form', () => {
    expect(confirmStateAfter({ ok: true })).toBe('held');
    expect(confirmStateAfter({ ok: false, error: problem(409, 'tutoring.family_notice_required') })).toBe('notice');
    expect(confirmStateAfter({ ok: false, error: problem(409, 'tutoring.slot_taken') })).toBe('slotTaken');
    expect(confirmStateAfter({ ok: false, error: problem(422, 'tutoring.learner_not_eligible') })).toBe('form');
    expect(confirmStateAfter({ ok: false, error: problem(429, 'x') })).toBe('form');
  });
});

describe('the hold countdown and the pay step', () => {
  const now = Date.parse('2030-01-01T12:00:00Z');

  it('counts the time left and never goes below zero', () => {
    expect(holdRemainingMs('2030-01-01T12:15:00Z', now)).toBe(15 * 60_000);
    expect(holdRemainingMs('2030-01-01T11:59:00Z', now)).toBe(0);
    expect(holdRemainingMs(undefined, now)).toBe(0);
    expect(holdRemainingMs('nonsense', now)).toBe(0);
  });

  it('writes minutes and seconds, rounded up to the second', () => {
    expect(formatCountdown(15 * 60_000)).toBe('15:00');
    expect(formatCountdown(61_000)).toBe('1:01');
    expect(formatCountdown(59_001)).toBe('1:00');
    expect(formatCountdown(500)).toBe('0:01');
    expect(formatCountdown(0)).toBe('0:00');
    expect(formatCountdown(-5)).toBe('0:00');
  });

  it('announces the last minute and reads the booking again at a bounded rate', () => {
    expect(LAST_MINUTE_MS).toBe(60_000);
    expect(HOLD_REFRESH_MS).toBeGreaterThanOrEqual(15_000);
  });

  it('is the pay step for a held booking with time left that the API lets the person pay', () => {
    const held = { status: 'HELD', holdExpiresAt: '2030-01-01T12:10:00Z', capabilities: { canPay: true } } as const;
    expect(payStepOf(held, now)).toBe('pay');
    expect(payStepOf({ ...held, capabilities: { canPay: false } }, now)).toBe('over');
    expect(payStepOf({ ...held, capabilities: undefined }, now)).toBe('pay');
  });

  it('is expired only when the API says EXPIRED; a hold past the phone\'s clock is "checking" (the clock may be wrong, a payment may be on its way)', () => {
    expect(payStepOf({ status: 'EXPIRED' }, now)).toBe('expired');
    expect(payStepOf({ status: 'HELD', holdExpiresAt: '2030-01-01T11:59:59Z', capabilities: { canPay: true } }, now)).toBe('checking');
    expect(payStepOf({ status: 'HELD', holdExpiresAt: '2030-01-01T12:00:00Z', capabilities: { canPay: true } }, now)).toBe('checking');
    expect(payStepOf({ status: 'HELD', capabilities: { canPay: true } }, now)).toBe('checking');
  });

  it('asks the server often while it is checking, and not at all once the booking left HELD', () => {
    expect(HOLD_CHECK_MS).toBeLessThan(HOLD_REFRESH_MS);
    expect(HOLD_CHECK_MS).toBeGreaterThanOrEqual(2_000);
  });

  it('is paid for every state after payment and over for the rest', () => {
    for (const status of ['CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'DISPUTED'] as const) expect(payStepOf({ status }, now)).toBe('paid');
    for (const status of ['CANCELLED', 'REFUNDED'] as const) expect(payStepOf({ status }, now)).toBe('over');
  });
});

describe('when Join is on', () => {
  const opens = '2030-01-01T11:50:00Z';
  const ends = '2030-01-01T13:00:00Z';
  const at = (iso: string) => Date.parse(iso);
  const lesson = (over: object = {}) => ({ status: 'CONFIRMED' as const, endsAt: ends, capabilities: { canJoin: false, joinOpensAt: opens }, ...over });

  it('follows the API when it says the person can join', () => {
    expect(joinStateOf(lesson({ capabilities: { canJoin: true, joinOpensAt: opens } }), at('2030-01-01T11:00:00Z'))).toBe('open');
  });

  it('is later before ten minutes ahead of the start, and open exactly at the opening time (the boundary counts)', () => {
    expect(joinStateOf(lesson(), at('2030-01-01T11:49:59Z'))).toBe('later');
    expect(joinStateOf(lesson(), at('2030-01-01T11:50:00Z'))).toBe('open');
    expect(joinStateOf(lesson(), at('2030-01-01T12:30:00Z'))).toBe('open');
  });

  it('is closed at the end and after, and for a lesson that is not paid or is over', () => {
    expect(joinStateOf(lesson(), at('2030-01-01T12:59:59Z'))).toBe('open');
    expect(joinStateOf(lesson(), at('2030-01-01T13:00:00Z'))).toBe('closed');
    expect(joinStateOf(lesson({ capabilities: { canJoin: true } }), at('2030-01-01T13:00:01Z'))).toBe('closed');
    for (const status of ['HELD', 'EXPIRED', 'COMPLETED', 'CANCELLED', 'REFUNDED', 'DISPUTED'] as const) expect(joinStateOf(lesson({ status }), at('2030-01-01T12:00:00Z'))).toBe('closed');
    expect(joinStateOf(lesson({ status: 'IN_PROGRESS' }), at('2030-01-01T12:00:00Z'))).toBe('open');
  });

  it('stays later without an opening time', () => {
    expect(joinStateOf(lesson({ capabilities: { canJoin: false } }), at('2030-01-01T12:00:00Z'))).toBe('later');
    expect(joinStateOf({ status: 'CONFIRMED' }, at('2030-01-01T12:00:00Z'))).toBe('later');
  });

  it('reads a refused join', () => {
    expect(joinProblemOf(problem(409, 'classroom.join_not_open'))).toBe('notOpen');
    expect(joinProblemOf(problem(409, 'classroom.join_closed'))).toBe('closed');
    expect(joinProblemOf(problem(409, 'tutoring.not_joinable'))).toBe('notJoinable');
    expect(joinProblemOf(problem(409, 'tutoring.learner_unavailable'))).toBe('learnerUnavailable');
    expect(joinProblemOf(problem(503, 'classroom.unavailable'))).toBe('unavailable');
    expect(joinProblemOf(problem(503, 'other'))).toBe('unavailable');
    expect(joinProblemOf(problem(429, 'x'))).toBe('rateLimited');
    expect(joinProblemOf(new Error('x'))).toBe('other');
  });

  it('knows the providers by name, in any case', () => {
    expect(isSimulatedProvider('SIMULATED')).toBe(true);
    expect(isSimulatedProvider('simulated')).toBe(true);
    expect(isSimulatedProvider('REALTIMEKIT')).toBe(false);
    expect(isRealtimeKitProvider('REALTIMEKIT')).toBe(true);
    expect(isRealtimeKitProvider('realtimekit')).toBe(true);
    expect(isRealtimeKitProvider('ZOOM')).toBe(false);
    expect(isRealtimeKitProvider(undefined)).toBe(false);
  });
});

describe('chips and lines', () => {
  it('has a tone for every status and a word for every one the app knows', () => {
    expect(statusTone('CONFIRMED')).toBe('good');
    expect(statusTone('COMPLETED')).toBe('good');
    expect(statusTone('CANCELLED')).toBe('bad');
    expect(statusTone('DISPUTED')).toBe('bad');
    expect(statusTone('HELD')).toBe('neutral');
    expect(statusTone(undefined)).toBe('neutral');
    expect(knownStatus('REFUNDED')).toBe('REFUNDED');
    expect(knownStatus('SOMETHING_NEW')).toBe('HELD');
    expect(knownStatus(undefined)).toBe('HELD');
  });

  it('shows a cancellation code the app does not know as another reason, never a raw code', () => {
    expect(knownCancelCode('LEARNER_UNWELL')).toBe('LEARNER_UNWELL');
    expect(knownCancelCode('NEW_CODE')).toBe('OTHER');
    expect(knownCancelCode(undefined)).toBe('OTHER');
    expect(knownCancelledBy('TUTOR')).toBe('TUTOR');
    expect(knownCancelledBy('SOMEONE')).toBeNull();
  });

  it('offers a family only its own reasons and a tutor only the tutor\'s', () => {
    expect([...FAMILY_CANCEL_REASONS]).toEqual(['SCHEDULE_CHANGE', 'NO_LONGER_NEEDED', 'LEARNER_UNWELL', 'TECHNICAL_PROBLEM', 'OTHER']);
    expect([...TUTOR_CANCEL_REASONS]).toEqual(['TUTOR_UNAVAILABLE', 'TECHNICAL_PROBLEM', 'OTHER']);
    for (const code of [...FAMILY_CANCEL_REASONS, ...TUTOR_CANCEL_REASONS]) expect(CANCEL_CODES).toContain(code);
    expect([...FAMILY_CANCEL_REASONS, ...TUTOR_CANCEL_REASONS]).not.toContain('LEARNER_LINK_ENDED');
    expect([...FAMILY_CANCEL_REASONS, ...TUTOR_CANCEL_REASONS]).not.toContain('ACCOUNT_ERASED');
    expect(DISPUTE_REASONS).toHaveLength(6);
  });

  it('says how far a refund is', () => {
    expect(refundLineOf({ status: 'REQUESTED' })).toBe('owed');
    expect(refundLineOf({ status: 'APPROVED' })).toBe('approved');
    expect(refundLineOf({ status: 'RECORDED' })).toBe('returned');
    expect(refundLineOf(undefined)).toBeNull();
    expect(knownOutcome('COMPLETED')).toBe('COMPLETED');
    expect(knownOutcome('REFUNDED')).toBe('REFUNDED');
    expect(knownOutcome('OTHER')).toBeNull();
  });

  it('reads the cancel and dispute windows the API named', () => {
    const now = Date.parse('2030-01-01T12:00:00Z');
    expect(cancelIsFree({ cancelFreeUntil: '2030-01-01T12:00:01Z' }, now)).toBe(true);
    expect(cancelIsFree({ cancelFreeUntil: '2030-01-01T12:00:00Z' }, now)).toBe(false);
    expect(cancelIsFree({}, now)).toBeNull();
    expect(cancelIsFree({ cancelFreeUntil: 'x' }, now)).toBeNull();
    expect(disputeWindowOpen({ disputeUntil: '2030-01-01T12:00:01Z' }, now)).toBe(true);
    expect(disputeWindowOpen({ disputeUntil: '2030-01-01T12:00:00Z' }, now)).toBe(false);
    expect(disputeWindowOpen({}, now)).toBe(false);
    expect(DISPUTE_NOTE_MAX).toBe(1000);
  });
});

describe('learners, age bands and the wallet', () => {
  const learner = (id: string, firstName: string) => ({ id, firstName, kind: 'OWN' as const });

  it('chooses a learner for the person only when there is exactly one', () => {
    expect(defaultLearnerId([learner('a', 'Ada')])).toBe('a');
    expect(defaultLearnerId([learner('a', 'Ada'), learner('b', 'Bo')])).toBe('');
    expect(defaultLearnerId([])).toBe('');
    expect(defaultLearnerId(undefined)).toBe('');
  });

  it('lists the learners that have a name as filter choices', () => {
    expect(learnerFilterOptions([learner('a', 'Ada'), { id: 'b', kind: 'OWN' as const }])).toEqual([{ id: 'a', name: 'Ada' }]);
  });

  it('knows the age bands the API sends and no more', () => {
    expect(knownAgeBand('AGE_6_TO_9')).toBe('AGE_6_TO_9');
    expect(knownAgeBand('ADULT')).toBe('ADULT');
    expect(knownAgeBand('AGE_99')).toBeNull();
    expect(knownAgeBand(undefined)).toBeNull();
  });

  it('signs ledger entries: earnings add, reversals and payouts take away, bookkeeping has no sign', () => {
    expect(entrySign('EARNING_PENDING')).toBe('+');
    expect(entrySign('PAYOUT_RETURNED')).toBe('+');
    expect(entrySign('REVERSAL')).toBe('-');
    expect(entrySign('PAYOUT')).toBe('-');
    expect(entrySign('COMMISSION')).toBe('');
    expect(entrySign('EARNING_RELEASED')).toBe('');
    expect(entrySign('COMMISSION_REVERSAL')).toBe('');
    expect(entrySign(undefined)).toBe('');
    expect(knownEntryType('PAYOUT')).toBe('PAYOUT');
    expect(knownEntryType('NEW')).toBe('OTHER');
  });

  it('shows an empty wallet when nothing was earned (no zero money)', () => {
    expect(walletIsEmpty(undefined)).toBe(true);
    expect(walletIsEmpty([])).toBe(true);
    expect(walletIsEmpty([{ pendingMinor: 0 }])).toBe(true);
    expect(walletIsEmpty([{ pendingMinor: 0 }, { availableMinor: 5 }])).toBe(false);
  });

  it('pages within a bound', () => {
    expect(nextPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextPage({ nextCursor: 'c' }, MAX_PAGES)).toBeUndefined();
    expect(nextPage({}, 1)).toBeUndefined();
  });
});
