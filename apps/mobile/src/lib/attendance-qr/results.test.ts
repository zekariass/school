import { describe, expect, it } from 'vitest';

import { OWN_KEYS, SCAN_KEYS } from './labels';
import { classifyAnswer, refusalKey } from './online';
import {
  RESULT_CODES,
  describeCardScan,
  describeOwnCheckin,
  isRateLimited,
  readCheckinBody,
  resultOfProblem,
  type CheckinOutcome,
  type ResultCode,
} from './results';

const STUDENT = '33333333-3333-4333-8333-333333333333';

const outcome = (result: ResultCode, extra: Partial<CheckinOutcome> = {}): CheckinOutcome => ({
  result,
  status: null,
  minutesLate: null,
  person: null,
  code: null,
  detail: null,
  ...extra,
});

describe('readCheckinBody', () => {
  it('reads an accepted answer with the first name and picture the API returned', () => {
    const read = readCheckinBody({
      result: 'ACCEPTED',
      status: 'LATE',
      minutesLate: 7,
      checkinId: STUDENT,
      person: { firstName: ' Abel ', personId: STUDENT, avatar: { id: 'media-1' }, avatarConfig: { color: '#336699' } },
    });
    expect(read).toMatchObject({
      result: 'ACCEPTED',
      status: 'LATE',
      minutesLate: 7,
      person: { firstName: 'Abel', personId: STUDENT, avatarMediaId: 'media-1', avatarConfig: { color: '#336699' } },
    });
  });

  it('shows no person unless the API named one with a first name', () => {
    expect(readCheckinBody({ result: 'ACCEPTED' })!.person).toBeNull();
    expect(readCheckinBody({ result: 'ACCEPTED', person: { firstName: '  ' } })!.person).toBeNull();
    expect(readCheckinBody({ result: 'REJECTED_INVALID', person: null })!.person).toBeNull();
  });

  it('is null for anything that is not a check-in answer', () => {
    expect(readCheckinBody(null)).toBeNull();
    expect(readCheckinBody({ result: 'MAYBE' })).toBeNull();
    expect(readCheckinBody({ title: 'Forbidden', status: 403 })).toBeNull();
    expect(readCheckinBody([{ result: 'ACCEPTED' }])).toBeNull();
  });
});

describe('what a student is told about their own check-in', () => {
  it('has words for every result, and a tone that matches', () => {
    for (const result of RESULT_CODES) {
      const view = describeOwnCheckin(outcome(result));
      expect(OWN_KEYS).toContain(view.key);
    }
    expect(describeOwnCheckin(outcome('ACCEPTED', { status: 'PRESENT' }))).toEqual({ tone: 'success', key: 'own.accepted' });
    expect(describeOwnCheckin(outcome('ACCEPTED', { status: 'LATE', minutesLate: 6 }))).toEqual({ tone: 'late', key: 'own.acceptedLate' });
    expect(describeOwnCheckin(outcome('REJECTED_DUPLICATE')).tone).toBe('info');
    expect(describeOwnCheckin(outcome('REJECTED_EXPIRED')).key).toBe('own.expired');
    expect(describeOwnCheckin(outcome('REJECTED_NOT_ENROLLED')).key).toBe('own.notEnrolled');
    expect(describeOwnCheckin(outcome('REJECTED_WINDOW')).key).toBe('own.window');
    expect(describeOwnCheckin(outcome('REJECTED_CONFLICT')).key).toBe('own.conflict');
  });
});

describe('what a teacher is told about a scanned card', () => {
  it('has words for every result, with and without a name', () => {
    const person = { firstName: 'Abel', personId: STUDENT, avatarMediaId: null, avatarConfig: null };
    for (const result of RESULT_CODES) {
      expect(SCAN_KEYS).toContain(describeCardScan(outcome(result)).key);
      expect(SCAN_KEYS).toContain(describeCardScan(outcome(result, { person })).key);
    }
    expect(describeCardScan(outcome('ACCEPTED', { status: 'PRESENT', person }))).toEqual({ tone: 'success', key: 'scan.acceptedNamed' });
    expect(describeCardScan(outcome('ACCEPTED', { status: 'LATE', person }))).toEqual({ tone: 'late', key: 'scan.acceptedLateNamed' });
    expect(describeCardScan(outcome('ACCEPTED', { status: 'PRESENT' })).key).toBe('scan.accepted');
    expect(describeCardScan(outcome('REJECTED_CONFLICT', { person })).key).toBe('scan.conflictNamed');
    expect(describeCardScan(outcome('REJECTED_DUPLICATE', { person })).tone).toBe('info');
  });

  it('says little about a card that failed: one sentence for invalid and expired, nothing the API did not say', () => {
    const invalid = describeCardScan(outcome('REJECTED_INVALID'));
    expect(invalid).toEqual({ tone: 'error', key: 'scan.invalid' });
    // An expired card is answered like an unknown one to a card scanner: the app adds no "expired".
    expect(describeCardScan(outcome('REJECTED_EXPIRED'))).toEqual(invalid);
    // Even if a person were attached, an invalid card does not use the name.
    const person = { firstName: 'Abel', personId: null, avatarMediaId: null, avatarConfig: null };
    expect(describeCardScan(outcome('REJECTED_INVALID', { person }))).toEqual(invalid);
  });

  it('adds only that a revoked card goes to the office (and the name when the API gave one)', () => {
    expect(describeCardScan(outcome('REJECTED_REVOKED')).key).toBe('scan.revoked');
    const person = { firstName: 'Abel', personId: null, avatarMediaId: null, avatarConfig: null };
    expect(describeCardScan(outcome('REJECTED_REVOKED', { person })).key).toBe('scan.revokedNamed');
  });

  it('maps the code of a refused queued scan to the same results (the sync path sends the code, not a body)', () => {
    expect(resultOfProblem('attendance.credential_revoked')).toBe('REJECTED_REVOKED');
    expect(resultOfProblem('attendance.credential_invalid')).toBe('REJECTED_INVALID');
    expect(resultOfProblem('attendance.student_not_in_class')).toBe('REJECTED_NOT_ENROLLED');
    expect(resultOfProblem('attendance.checkin_window_closed')).toBe('REJECTED_WINDOW');
    expect(resultOfProblem('attendance.checkin_code_expired')).toBe('REJECTED_EXPIRED');
    expect(resultOfProblem('something.else')).toBeNull();
    expect(resultOfProblem(undefined)).toBeNull();
  });
});

describe('classifyAnswer (the HTTP answer of an online check-in)', () => {
  it('reads 200 ACCEPTED and the 409 of a logged refusal as results', () => {
    expect(classifyAnswer(200, { result: 'ACCEPTED', status: 'PRESENT' })).toMatchObject({ kind: 'result', outcome: { result: 'ACCEPTED' } });
    for (const result of RESULT_CODES.filter((code) => code !== 'ACCEPTED')) {
      expect(classifyAnswer(409, { result, code: 'attendance.checkin_duplicate', detail: 'x' })).toMatchObject({ kind: 'result', outcome: { result } });
    }
  });

  it('a 429 is a wait, with the seconds when the server said', () => {
    expect(classifyAnswer(429, { code: 'attendance.checkin_rate_limited' }, 12)).toEqual({ kind: 'throttled', retryAfterSeconds: 12 });
    expect(classifyAnswer(429, null)).toEqual({ kind: 'throttled', retryAfterSeconds: null });
    expect(isRateLimited(undefined, 'attendance.scan_rate_limited')).toBe(true);
  });

  it('a 404 is "not found" (another school looks like this); other refusals keep their code', () => {
    expect(classifyAnswer(404, { title: 'Not found' })).toEqual({ kind: 'not-found' });
    const refused = classifyAnswer(403, { code: 'attendance.checkin_not_allowed', detail: 'No.' });
    expect(refused).toEqual({ kind: 'refused', status: 403, code: 'attendance.checkin_not_allowed', detail: 'No.' });
    expect(refusalKey(refused as never)).toBe('own.notAllowed');
    expect(refusalKey({ kind: 'not-found' })).toBe('own.notFound');
    expect(refusalKey({ kind: 'refused', status: 403, code: 'attendance.method_disabled', detail: null })).toBe('own.methodOff');
    expect(refusalKey({ kind: 'refused', status: 403, code: 'attendance.school_not_active', detail: null })).toBe('own.schoolNotActive');
    expect(refusalKey({ kind: 'refused', status: 503, code: 'attendance.secrets_unavailable', detail: null })).toBe('own.failed');
  });

  it('a 409 that is not a check-in answer (a different conflict) is a refusal, not a result', () => {
    expect(classifyAnswer(409, { code: 'attendance.session_locked', status: 409 })).toMatchObject({ kind: 'refused', status: 409, code: 'attendance.session_locked' });
  });
});
