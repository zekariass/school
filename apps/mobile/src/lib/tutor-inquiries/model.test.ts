import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import {
  EMPTY_DRAFT,
  ageBandsFor,
  buildStartRequest,
  canReportMessage,
  classifyStartFailure,
  closedNote,
  counterpartOf,
  inquiryState,
  isDraftNotice,
  mayStart,
  reportableTutorId,
  rowState,
  sendable,
  showsInquiryEntry,
  startAttemptFor,
  validateStart,
  withRole,
  type StartDraft,
} from './model';
import type { InquiryCapabilities } from './types';

const NOTICE = { versionId: 'v1', versionLabel: '1', languageCode: 'en', title: 'Notice', content: 'Text' };
const CAPS: InquiryCapabilities = {
  mayInquire: true,
  isTutor: false,
  familyNotice: NOTICE,
  dailyNewInquiries: 5,
  firstMessageMaxChars: 100,
  ageBands: ['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT'],
};

describe('who is offered the form', () => {
  it('only when the API says the caller may and sent the notice', () => {
    expect(mayStart(CAPS)).toBe(true);
    expect(mayStart({ ...CAPS, mayInquire: false })).toBe(false);
    expect(mayStart({ ...CAPS, isTutor: true })).toBe(false);
    const { familyNotice: _omit, ...without } = CAPS;
    expect(mayStart(without)).toBe(false);
    expect(mayStart(undefined)).toBe(false);
  });
  it('the entry is for someone who may contact tutors or is a tutor', () => {
    expect(showsInquiryEntry(CAPS)).toBe(true);
    expect(showsInquiryEntry({ ...CAPS, mayInquire: false, isTutor: true })).toBe(true);
    expect(showsInquiryEntry({ ...CAPS, mayInquire: false })).toBe(false);
    expect(showsInquiryEntry(undefined)).toBe(false);
  });
});

describe('the start form', () => {
  const ready: StartDraft = { role: 'PARENT', ageBand: 'PRIMARY', subject: 'Maths', body: '  Hello\u0007 there  ', noticeReadVersion: 'v1' };

  it('offers the API\'s bands that fit the answer', () => {
    expect(ageBandsFor('PARENT', CAPS)).toEqual(['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY']);
    expect(ageBandsFor('LEARNER', CAPS)).toEqual(['ADULT']);
    expect(ageBandsFor(null, CAPS)).toEqual([]);
  });
  it('picks the only band of an adult learner and drops a band that no longer fits', () => {
    expect(withRole({ ...EMPTY_DRAFT, ageBand: 'PRIMARY' }, 'LEARNER', CAPS).ageBand).toBe('ADULT');
    expect(withRole({ ...EMPTY_DRAFT, role: 'LEARNER', ageBand: 'ADULT' }, 'PARENT', CAPS).ageBand).toBeNull();
    expect(withRole({ ...EMPTY_DRAFT, role: 'PARENT', ageBand: 'PRIMARY' }, 'PARENT', CAPS).ageBand).toBe('PRIMARY');
  });
  it('names the first thing wrong', () => {
    expect(validateStart(EMPTY_DRAFT, CAPS, NOTICE)).toBe('roleRequired');
    expect(validateStart({ ...ready, ageBand: null }, CAPS, NOTICE)).toBe('ageRequired');
    expect(validateStart({ ...ready, ageBand: 'ADULT' }, CAPS, NOTICE)).toBe('ageRequired');
    expect(validateStart({ ...ready, body: ' \n ' }, CAPS, NOTICE)).toBe('bodyRequired');
    expect(validateStart({ ...ready, body: 'x'.repeat(101) }, CAPS, NOTICE)).toBe('bodyTooLong');
    expect(validateStart({ ...ready, noticeReadVersion: 'old' }, CAPS, NOTICE)).toBe('noticeRequired'); // a tick for an older notice does not count
    expect(validateStart(ready, CAPS, NOTICE)).toBeNull();
    expect(validateStart({ ...ready, body: 'x'.repeat(100) }, CAPS, NOTICE)).toBeNull();
  });
  it('builds exactly what the API takes: ids, a band, the listed subject, the cleaned words and the notice version', () => {
    const request = buildStartRequest('t1', ready, CAPS, NOTICE, 'c1');
    expect(request).toEqual({
      tutorId: 't1',
      inquirerRole: 'PARENT',
      ageBand: 'PRIMARY',
      subjectName: 'Maths',
      body: 'Hello there',
      clientRequestId: 'c1',
      familyNoticeVersionId: 'v1',
    });
    expect(Object.keys(request!).sort()).toEqual(['ageBand', 'body', 'clientRequestId', 'familyNoticeVersionId', 'inquirerRole', 'subjectName', 'tutorId']);
  });
  it('leaves the subject out when none was chosen and refuses an invalid draft', () => {
    expect(buildStartRequest('t1', { ...ready, subject: '' }, CAPS, NOTICE, 'c1')).not.toHaveProperty('subjectName');
    expect(buildStartRequest('t1', { ...ready, noticeReadVersion: null }, CAPS, NOTICE, 'c1')).toBeNull();
  });
  it('keeps the ids of an unchanged retry and renews them after any change', () => {
    let n = 0;
    const id = () => `id${++n}`;
    const body = buildStartRequest('t1', ready, CAPS, NOTICE, '')!;
    const { clientRequestId: _a, ...rest } = body;
    const first = startAttemptFor(null, rest, id);
    expect(startAttemptFor(first, rest, id)).toBe(first);
    expect(startAttemptFor(first, { ...rest, body: 'Other' }, id)).not.toBe(first);
    expect(startAttemptFor(first, { ...rest, ageBand: 'LOWER_SECONDARY' }, id).clientRequestId).not.toBe(first.clientRequestId);
    expect(startAttemptFor(first, { ...rest, familyNoticeVersionId: 'v2' }, id)).not.toBe(first);
  });
});

describe('a failed start', () => {
  const problem = (status: number, code: string, detail = 'The API says so.') =>
    new ApiRequestError(status, { type: 'about:blank', title: 'x', status, detail, code } as never);
  it('shows the API\'s own words and never explains a refusal', () => {
    expect(classifyStartFailure(problem(403, 'messaging.not_allowed'))).toEqual({ kind: 'refused', detail: 'The API says so.', retryAfterSeconds: undefined });
    expect(classifyStartFailure(problem(409, 'tutor_inquiry.already_open')).kind).toBe('refused');
  });
  it('tells a changed notice, a limit and no connection apart', () => {
    expect(classifyStartFailure(problem(409, 'tutor_inquiry.notice_required')).kind).toBe('noticeChanged');
    expect(classifyStartFailure(new ApiRequestError(429, { type: 'about:blank', title: 'x', status: 429, detail: 'Later', code: 'tutor_inquiry.daily_limit' } as never, { retryAfterSeconds: 60 }))).toEqual({
      kind: 'rateLimited',
      detail: 'Later',
      retryAfterSeconds: 60,
    });
    expect(classifyStartFailure(new ApiRequestError(undefined)).kind).toBe('offline');
  });
});

describe('one inquiry', () => {
  const summary = { status: 'OPEN', closedReason: undefined, myRole: 'INQUIRER' } as const;
  it('is open, read only or closed exactly as the API says', () => {
    expect(inquiryState({ canPost: true, summary: { status: 'OPEN' } })).toBe('open');
    expect(inquiryState({ canPost: true, summary: { status: 'REPLIED' } })).toBe('open');
    expect(inquiryState({ canPost: false, summary: { status: 'OPEN' } })).toBe('readOnly');
    expect(inquiryState({ canPost: false, summary: { status: 'CLOSED' } })).toBe('closed');
    expect(inquiryState({ canPost: true, summary: { status: 'BLOCKED' } })).toBe('closed');
    expect(rowState({ status: 'REPLIED' })).toBe('open');
    expect(rowState({ status: 'BLOCKED' })).toBe('closed');
  });
  it('says about a close no more than the person already knows', () => {
    expect(closedNote({ ...summary, status: 'BLOCKED' })).toBe('blockedByMe');
    expect(closedNote({ ...summary, status: 'CLOSED', closedReason: 'INQUIRER' })).toBe('closedByMe');
    expect(closedNote({ ...summary, status: 'CLOSED', closedReason: 'TUTOR' })).toBe('closed');
    expect(closedNote({ myRole: 'TUTOR', status: 'CLOSED', closedReason: 'TUTOR' })).toBe('closedByMe');
    // the other side of a block gets a plain CLOSED without a reason, and so does a close for an inactive or suspended listing
    expect(closedNote({ ...summary, status: 'CLOSED', closedReason: undefined })).toBe('closed');
    expect(closedNote({ ...summary, status: 'CLOSED', closedReason: 'LISTING_SUSPENDED' })).toBe('closed');
  });
  it('shows a tutor only a role label, and a family the tutor\'s public name', () => {
    const base = { inquirerRole: 'PARENT' as const };
    expect(counterpartOf({ ...base, myRole: 'TUTOR', counterpart: { role: 'PARENT' } })).toEqual({ kind: 'family', role: 'PARENT' });
    expect(counterpartOf({ ...base, myRole: 'INQUIRER', counterpart: { role: 'TUTOR', tutorId: 't', displayName: 'Abebe' } })).toEqual({ kind: 'tutor', name: 'Abebe' });
  });
  it('has a profile to report only for the family side', () => {
    expect(reportableTutorId({ myRole: 'INQUIRER', counterpart: { role: 'TUTOR', tutorId: 't' } })).toBe('t');
    expect(reportableTutorId({ myRole: 'TUTOR', counterpart: { role: 'PARENT' } })).toBeNull();
  });
  it('offers to report the other side\'s message while it has its words', () => {
    expect(canReportMessage({ mine: false, status: 'SENT' })).toBe(true);
    expect(canReportMessage({ mine: true, status: 'SENT' })).toBe(false);
    expect(canReportMessage({ mine: false, status: 'HIDDEN' })).toBe(false);
  });
  it('sends only a non-blank message within the limit', () => {
    expect(sendable('hi', 2000)).toBe(true);
    expect(sendable('  ', 2000)).toBe(false);
    expect(sendable('x'.repeat(2001), 2000)).toBe(false);
  });
});

describe('a draft notice', () => {
  it('is marked as the version label says, like the web', () => {
    expect(isDraftNotice({ versionLabel: 'DRAFT 1' })).toBe(true);
    expect(isDraftNotice({ versionLabel: 'v1 (draft)' })).toBe(true);
    expect(isDraftNotice({ versionLabel: '1.0' })).toBe(false);
    expect(isDraftNotice(undefined)).toBe(false);
  });
});
