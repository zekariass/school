import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';
import { clockFrom, remainingMs } from '@/lib/quizzes/clock';

import {
  END_TEXT,
  MAX_SEGMENTS,
  SAVE_STATUS_LABEL,
  answeredTotal,
  attemptEnded,
  endAfterRefusal,
  endOfSession,
  examActions,
  followSchool,
  pagesHolding,
  schoolAnswers,
  firstNumberOfPage,
  hasUnsaved,
  minutesLeft,
  segmentsFor,
  serverNowMs,
} from './model';
import { classifySaveFailure, isAccessCodeInvalid, isAttemptClosed, isDeviceChanged, isExamsOff, isUnconfirmed, retryAfterSeconds } from './errors';

const problem = (status: number, code: string, retryAfterSeconds?: number) =>
  new ApiRequestError(status, { status, code, title: 't', detail: "The API's sentence." } as never, { retryAfterSeconds });

describe('what an exam card offers', () => {
  it('follows the card: start or continue only when the API says canStart', () => {
    expect(examActions({ canStart: true, attempt: 'NOT_STARTED', state: 'OPEN' })).toEqual({ open: true, resume: false, over: false });
    expect(examActions({ canStart: true, attempt: 'IN_PROGRESS', state: 'OPEN' })).toEqual({ open: true, resume: true, over: false });
    expect(examActions({ canStart: false, attempt: 'NOT_STARTED', state: 'SCHEDULED' })).toEqual({ open: false, resume: false, over: false });
    expect(examActions({ canStart: false, attempt: 'SUBMITTED', state: 'OPEN' })).toEqual({ open: false, resume: false, over: true });
    expect(examActions({ canStart: false, attempt: 'NOT_STARTED', state: 'CLOSED' }).over).toBe(true);
  });

  it('says when the attempt is over (so that the device key can go)', () => {
    expect(attemptEnded({ attempt: 'SUBMITTED', state: 'OPEN' })).toBe(true);
    expect(attemptEnded({ attempt: 'IN_PROGRESS', state: 'CLOSED' })).toBe(true);
    expect(attemptEnded({ attempt: 'IN_PROGRESS', state: 'OPEN' })).toBe(false);
    expect(attemptEnded({ attempt: 'NOT_STARTED', state: 'SCHEDULED' })).toBe(false);
  });
});

describe('the progress of a paper', () => {
  it('starts from the API count and follows the answers of the pages that were opened', () => {
    const initial = { q1: true, q2: false, q3: false };
    // q1 cleared, q2 answered, q3 left alone
    const drafts = { q1: { answer: {} }, q2: { answer: { optionId: 'a' } }, q3: { answer: {} } };
    expect(answeredTotal(5, initial, drafts, 20)).toBe(5);
    expect(answeredTotal(5, initial, { ...drafts, q3: { answer: { text: 'x' } } }, 20)).toBe(6);
    expect(answeredTotal(0, { q1: true }, { q1: { answer: {} } }, 20)).toBe(0);
    expect(answeredTotal(19, { q: false }, { q: { answer: { value: true } } }, 20)).toBe(20);
    expect(answeredTotal(20, { a: false, b: false }, { a: { answer: { value: true } }, b: { answer: { value: true } } }, 20)).toBe(20);
  });

  it('has one segment per page, then a plain bar', () => {
    expect(segmentsFor(3, 1)).toEqual({ kind: 'segments', states: ['done', 'current', 'todo'] });
    expect(segmentsFor(1, 0)).toEqual({ kind: 'segments', states: ['current'] });
    expect(segmentsFor(MAX_SEGMENTS + 1, 0)).toEqual({ kind: 'bar', fraction: 1 / (MAX_SEGMENTS + 1) });
    expect(segmentsFor(50, 49)).toEqual({ kind: 'bar', fraction: 1 });
  });

  it('numbers the questions of a page from the API page size', () => {
    expect(firstNumberOfPage(0, 5)).toBe(1);
    expect(firstNumberOfPage(2, 5)).toBe(11);
  });
});

describe('time', () => {
  const clock = clockFrom({ serverTime: '2026-03-01T08:00:00Z', deadlineAt: '2026-03-01T08:30:00Z' }, 1000);

  it("counts down from the server's values on the monotonic clock only", () => {
    expect(remainingMs(clock, 1000)).toBe(30 * 60_000);
    expect(remainingMs(clock, 1000 + 29 * 60_000)).toBe(60_000);
  });

  it('estimates the server time for a signal without reading the phone date', () => {
    expect(serverNowMs(clock, 1000)).toBe(Date.parse('2026-03-01T08:00:00Z'));
    expect(serverNowMs(clock, 11_000)).toBe(Date.parse('2026-03-01T08:00:10Z'));
  });

  it('tells a screen reader whole minutes, rounded up', () => {
    expect([minutesLeft(0), minutesLeft(1), minutesLeft(60_000), minutesLeft(61_000)]).toEqual([0, 1, 1, 2]);
  });
});

describe('the saving state', () => {
  it('has a message for every state and counts what was not sent as unsaved', () => {
    expect(Object.keys(SAVE_STATUS_LABEL).sort()).toEqual(['closed', 'device', 'failed', 'idle', 'pending', 'retrying', 'saved', 'saving']);
    expect(['pending', 'saving', 'retrying', 'failed', 'device'].every((status) => hasUnsaved(status as never))).toBe(true);
    expect(['idle', 'saved', 'closed'].some((status) => hasUnsaved(status as never))).toBe(false);
  });
});

describe('what the API refusals mean', () => {
  it('recognises the exam codes', () => {
    expect(isAttemptClosed(problem(409, 'exam.attempt_closed'))).toBe(true);
    expect(isAttemptClosed(problem(409, 'exam.closed'))).toBe(true);
    expect(isAttemptClosed(problem(409, 'exam.not_open_yet'))).toBe(false);
    expect(isDeviceChanged(problem(409, 'exam.device_changed'))).toBe(true);
    expect(isAccessCodeInvalid(problem(403, 'exam.access_code_invalid'))).toBe(true);
    expect(isExamsOff(problem(403, 'exam.feature_disabled'))).toBe(true);
    expect(retryAfterSeconds(problem(429, 'exam.access_code_rate_limited', 90))).toBe(90);
    expect(retryAfterSeconds(problem(429, 'exam.access_code_rate_limited'))).toBe(60);
    expect(retryAfterSeconds(problem(403, 'x'))).toBeUndefined();
  });

  it('retries a lost connection, a server fault and a rate limit; ends on a closed attempt; stops on another device; shows a refusal', () => {
    expect(classifySaveFailure(new TypeError('offline'), 'x')).toEqual({ kind: 'retry' });
    expect(classifySaveFailure(problem(503, 'rate_limit.unavailable'), 'x')).toEqual({ kind: 'retry' });
    expect(classifySaveFailure(problem(429, 'rate', 7), 'x')).toEqual({ kind: 'retry', afterMs: 7000 });
    expect(classifySaveFailure(problem(409, 'exam.attempt_closed'), 'x')).toEqual({ kind: 'closed' });
    expect(classifySaveFailure(problem(404, 'exam.attempt_not_found'), 'x')).toEqual({ kind: 'closed', unavailable: true });
    expect(classifySaveFailure(problem(409, 'exam.device_changed'), 'x')).toEqual({ kind: 'device' });
    expect(classifySaveFailure(problem(403, 'exam.network_not_allowed'), 'x')).toEqual({ kind: 'rejected', message: "The API's sentence." });
  });
});

describe('what the screen may claim', () => {
  it('cannot confirm a request without a definitive answer', () => {
    expect(isUnconfirmed(new TypeError('timeout'))).toBe(true);
    expect(isUnconfirmed(new ApiRequestError(undefined))).toBe(true);
    expect(isUnconfirmed(new ApiRequestError(504))).toBe(true);
    expect(isUnconfirmed(new ApiRequestError(408))).toBe(true);
    expect(isUnconfirmed(problem(409, 'exam.closed'))).toBe(false);
    expect(isUnconfirmed(problem(503, 'rate_limit.unavailable'))).toBe(false);
  });

  it('says the time is over only when the server clock says so, and "unavailable" for a 404', () => {
    expect(endAfterRefusal(false, true)).toBe('timeUp');
    expect(endAfterRefusal(false, false)).toBe('closed');
    expect(endAfterRefusal(true, true)).toBe('unavailable');
    expect(endOfSession({ autoSubmitted: true })).toBe('timeUp');
    expect(endOfSession({})).toBe('submitted');
    expect(END_TEXT.submitted.body).toBeNull();
    expect(END_TEXT.closed.title).not.toBe(END_TEXT.timeUp.title);
  });

  it('finds the pages that hold questions', () => {
    const pages = { 0: { questions: [{ id: 'a' }, { id: 'b' }] }, 2: { questions: [{ id: 'c' }] } };
    expect(pagesHolding(pages, ['c', 'a'])).toEqual([0, 2]);
    expect(pagesHolding(pages, ['b'])).toEqual([0]);
    expect(pagesHolding(pages, [])).toEqual([]);
  });
});

describe("after a look at the school's answers", () => {
  const page = {
    questions: [{ id: 'q1' }, { id: 'q2' }],
    answers: [{ questionId: 'q1', answer: { text: 'school' } }],
  } as unknown as Parameters<typeof schoolAnswers>[0][number];

  it('lists every question of the pages, also one without an answer', () => {
    expect(schoolAnswers([page])).toEqual(
      new Map([
        ['q1', { text: 'school' }],
        ['q2', undefined],
      ]),
    );
  });

  it("shows the school's answer where the draft differs and leaves one that says the same", () => {
    const types = new Map([
      ['q1', 'SHORT_TEXT'],
      ['q2', 'SHORT_TEXT'],
      ['q3', 'SHORT_TEXT'],
    ] as const);
    const drafts = { q1: { answer: { text: 'phone' } }, q2: { answer: {} }, q3: { answer: { text: 'same ' } } };
    const school = new Map([
      ['q1', { text: 'school' }],
      ['q2', undefined],
      ['q3', { text: 'same' }],
    ]);
    const next = followSchool(drafts, types, school);
    expect(next.q1).toEqual({ answer: { text: 'school' } });
    expect(next.q2).toBe(drafts.q2);
    expect(next.q3).toBe(drafts.q3);
  });
});
