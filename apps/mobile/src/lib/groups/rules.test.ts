import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import {
  EMPTY_CLASS,
  EXPIRED_WATCH_MS,
  classImageTarget,
  expiredNeedsWatch,
  knownEnrolmentStatus,
  knownReviewReason,
  paymentIsForEnrolment,
  EMPTY_GROUP_FILTERS,
  ageKind,
  activeGroupFilters,
  attended,
  audienceGroups,
  classActions,
  classProblems,
  deadlineParts,
  defaultEligibleId,
  draftOfClass,
  draftOfSection,
  emptySection,
  enrolParams,
  enrolStateAfter,
  enrolmentInSection,
  enrolmentTone,
  groupFilterProblems,
  groupHoldProblemOf,
  groupJoinProblemOf,
  groupPayStepOf,
  groupRoomParams,
  groupSendsBackToTimes,
  isFullTime,
  isoDayIn,
  isoDayOfDate,
  learnerFits,
  mayAddSelf,
  mayStart,
  movedDeadline,
  nextSessionOf,
  parseEnrolParams,
  refundIfCancelled,
  refundStateOf,
  returnsToReview,
  rosterCounts,
  sectionActions,
  sectionNeedsRefresh,
  sectionProblems,
  sessionJoinState,
  sessionProgress,
  sessionsNeedRefresh,
  shownPrice,
  soonestFirst,
  splitByAge,
  splitTimes,
  timeById,
  toClassCreate,
  toClassUpdate,
  toGroupParams,
  toSectionCreate,
  totalOf,
  isGroupsDisabled,
} from './rules';
import type { ClassMine, GroupSession, WeeklyTime } from './types';

const A = '3f9c2a10-1d2e-4b7a-9c11-0a1b2c3d4e5f';
const B = '4a8d1b21-2e3f-4c8b-8d22-1b2c3d4e5f60';
const problem = (status: number, code: string) => new ApiRequestError(status, { type: 'about:blank', title: 'x', status, code } as never);
const KES = { code: 'KES', minorUnits: 2 };

describe('the routes: ids only', () => {
  it('puts the class and the time in the confirm route and nothing else', () => {
    expect(enrolParams(A, B)).toEqual({ classId: A, section: B });
    expect(parseEnrolParams({ classId: A, section: B })).toEqual({ classId: A, sectionId: B });
  });

  it('reads back nothing that is not two ids (so no request is made for it)', () => {
    for (const input of [{}, { classId: A }, { section: B }, { classId: 'x', section: B }, { classId: A, section: `${B}?x=1` }, { classId: A, section: 'Ada' }]) {
      expect(parseEnrolParams(input)).toBeNull();
    }
  });

  it('asks the classroom for a seat by a plain flag (the API gives the seat)', () => {
    expect(groupRoomParams(A, 'family')).toEqual({ sessionId: A });
    expect(groupRoomParams(A, 'watch')).toEqual({ sessionId: A, watch: '1' });
    expect(groupRoomParams(A, 'tutor')).toEqual({ sessionId: A, host: '1' });
  });
});

describe('who a class is for (D64: adults or children, never both)', () => {
  it('knows adults, children, and the invalid mixes', () => {
    expect(ageKind(['ADULT'])).toBe('adults');
    expect(ageKind(['PRIMARY'])).toBe('children');
    expect(ageKind(['PRIMARY', 'LOWER_SECONDARY'])).toBe('children');
    expect(ageKind(['ADULT', 'PRIMARY'])).toBe('mixed');
    expect(ageKind([])).toBe('none');
    expect(ageKind(undefined)).toBe('none');
  });

  it('fits a child to a children\'s class and an adult to an adult one', () => {
    expect(learnerFits({ minor: true }, ['PRIMARY'])).toBe(true);
    expect(learnerFits({ minor: false }, ['PRIMARY'])).toBe(false);
    expect(learnerFits({ minor: false }, ['ADULT'])).toBe(true);
    expect(learnerFits({ minor: true }, ['ADULT'])).toBe(false);
    // The adult themself (SELF) carries no `minor` flag: not a child.
    expect(learnerFits({}, ['ADULT'])).toBe(true);
    expect(learnerFits({}, ['PRIMARY'])).toBe(false);
  });

  it('leaves a class without a valid age rule to the API', () => {
    expect(learnerFits({ minor: true }, undefined)).toBe(true);
    expect(learnerFits({ minor: false }, ['ADULT', 'PRIMARY'])).toBe(true);
  });

  it('offers only the learners the class takes and lists the others with why', () => {
    const learners = [
      { id: 'self', kind: 'SELF' as const, minor: false },
      { id: 'kid', kind: 'OWN' as const, minor: true },
    ];
    const children = splitByAge(learners, ['LOWER_SECONDARY']);
    expect(children.eligible.map((l) => l.id)).toEqual(['kid']);
    expect(children.ineligible).toEqual([{ learner: learners[0], reason: 'adultInChildrenClass' }]);
    const adults = splitByAge(learners, ['ADULT']);
    expect(adults.eligible.map((l) => l.id)).toEqual(['self']);
    expect(adults.ineligible).toEqual([{ learner: learners[1], reason: 'childInAdultClass' }]);
  });

  it('chooses the only eligible learner, never one of several', () => {
    expect(defaultEligibleId([{ id: 'a' }])).toBe('a');
    expect(defaultEligibleId([{ id: 'a' }, { id: 'b' }])).toBe('');
    expect(defaultEligibleId([])).toBe('');
  });

  it('offers "Add myself" in an adult class when the adult is not a learner yet', () => {
    expect(mayAddSelf(['ADULT'], [{ kind: 'OWN' }])).toBe(true);
    expect(mayAddSelf(['ADULT'], [{ kind: 'SELF' }])).toBe(false);
    expect(mayAddSelf(['PRIMARY'], [])).toBe(false);
  });
});

const time = (over: Partial<WeeklyTime>): WeeklyTime => ({ id: 't', seatsLeft: 5, sessionCount: 4, pricePerSessionMinor: 5_000, totalMinor: 20_000, currencyCode: 'KES', firstSessionAt: '2026-12-15T13:00:00Z', ...over });

describe('weekly times', () => {
  it('puts the soonest first class first', () => {
    const list = soonestFirst([time({ id: 'b', firstSessionAt: '2026-12-22T13:00:00Z' }), time({ id: 'a', firstSessionAt: '2026-12-15T13:00:00Z' })]);
    expect(list.map((t) => t.id)).toEqual(['a', 'b']);
    expect(soonestFirst(undefined)).toEqual([]);
  });

  it('names the weekday in the person\'s zone (a late evening moves to the next day)', () => {
    // 15 Dec 2026 is a Tuesday (2).
    expect(isoDayIn('2026-12-15T13:00:00Z', 'UTC')).toBe(2);
    expect(isoDayIn('2026-12-15T22:30:00Z', 'Africa/Nairobi')).toBe(3);
    expect(isoDayIn('2026-12-15T22:30:00Z', 'America/New_York')).toBe(2);
    // Sunday is 7, not 0.
    expect(isoDayIn('2026-12-20T12:00:00Z', 'UTC')).toBe(7);
  });

  it('shows three times and counts the rest', () => {
    const times = ['a', 'b', 'c', 'd', 'e'].map((id) => time({ id }));
    expect(splitTimes(times, 3, false)).toEqual({ shown: times.slice(0, 3), hidden: 2 });
    expect(splitTimes(times, 3, true).hidden).toBe(0);
    expect(splitTimes(times.slice(0, 3), 3, false).hidden).toBe(0);
  });

  it('shows the total the API sent and never computes one', () => {
    expect(totalOf(time({ totalMinor: 20_000 }))).toBe(20_000);
    expect(totalOf(time({ totalMinor: undefined }))).toBeUndefined();
  });

  it('shows the soonest time\'s copied price, else the class\'s', () => {
    expect(shownPrice([time({ pricePerSessionMinor: 4_000, firstSessionAt: '2026-12-15T13:00:00Z' }), time({ pricePerSessionMinor: 6_000, firstSessionAt: '2026-12-22T13:00:00Z' })], 5_000)).toBe(4_000);
    expect(shownPrice([], 5_000)).toBe(5_000);
    expect(shownPrice(undefined, undefined)).toBeUndefined();
  });

  it('knows a full time and finds a time by id', () => {
    expect(isFullTime({ seatsLeft: 0 })).toBe(true);
    expect(isFullTime({ seatsLeft: undefined })).toBe(true);
    expect(isFullTime({ seatsLeft: 1 })).toBe(false);
    expect(timeById([time({ id: 'x' }), time({ id: 'y' })], 'y')?.id).toBe('y');
    expect(timeById([], 'y')).toBeUndefined();
  });
});

describe('the search form', () => {
  it('sends only what was chosen', () => {
    expect(toGroupParams(EMPTY_GROUP_FILTERS, KES)).toEqual({});
    const params = toGroupParams(
      { ...EMPTY_GROUP_FILTERS, q: '  maths ', subjectId: A, levelId: B, ageGroup: 'ADULT', mediaFormat: 'AUDIO', day: '3', timeFrom: '16:00', timeTo: '18:30', seatsAvailable: true, tutorId: A, tutorName: 'Ada', minPrice: '10', maxPrice: '25.50' },
      KES,
    );
    expect(params).toEqual({ q: 'maths', subjectId: A, levelId: B, ageGroup: 'ADULT', mediaFormat: 'AUDIO', day: 3, timeFrom: '16:00', timeTo: '18:30', seatsAvailable: true, tutorId: A, minPrice: 1000, maxPrice: 2550 });
  });

  it('turns typed prices into the currency\'s minor units and leaves prices out without a currency', () => {
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, minPrice: '12.5' }, KES)).toEqual({ minPrice: 1250 });
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, minPrice: '12.5' }, undefined)).toEqual({});
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, minPrice: 'abc' }, KES)).toEqual({});
  });

  it('sends a time window only with both ends, and never a name or a bad id', () => {
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, timeFrom: '16:00' }, KES)).toEqual({});
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, subjectId: 'not-an-id', tutorName: 'Ada' }, KES)).toEqual({});
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, day: '9' }, KES)).toEqual({});
  });

  it('checks the words, the price range and the time window like the tutor search', () => {
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, q: 'a' }, KES).q).toBe('queryShort');
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, q: 'a'.repeat(81) }, KES).q).toBe('queryLong');
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, minPrice: '20', maxPrice: '10' }, KES).price).toBe('priceOrder');
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, minPrice: 'x' }, KES).price).toBe('priceInvalid');
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, timeFrom: '16:00' }, KES).time).toBe('timeBoth');
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, timeFrom: '18:00', timeTo: '16:00' }, KES).time).toBe('timeOrder');
    expect(groupFilterProblems({ ...EMPTY_GROUP_FILTERS, q: 'maths' }, KES)).toEqual({});
  });

  it('counts the filters other than the words and the tutor\'s name', () => {
    expect(activeGroupFilters(EMPTY_GROUP_FILTERS)).toBe(0);
    expect(activeGroupFilters({ ...EMPTY_GROUP_FILTERS, q: 'maths', tutorName: 'Ada' })).toBe(0);
    expect(activeGroupFilters({ ...EMPTY_GROUP_FILTERS, subjectId: A, seatsAvailable: true, ageGroup: 'PRIMARY' })).toBe(3);
  });
});

describe('a refused hold', () => {
  it.each([
    ['tutoring.family_notice_required', 409, 'notice'],
    ['tutoring.section_full', 409, 'sectionFull'],
    ['tutoring.enrolment_closed', 409, 'closed'],
    ['tutoring.already_enrolled', 409, 'alreadyEnrolled'],
    ['tutoring.learner_busy', 409, 'learnerBusy'],
    ['tutoring.too_many_holds', 409, 'tooManyHolds'],
    ['tutoring.learner_not_eligible', 422, 'notEligible'],
    ['tutoring.payments_disabled', 409, 'paymentsDisabled'],
    ['tutoring.group_section_not_found', 404, 'gone'],
    ['tutoring.learner_not_found', 404, 'learnerGone'],
  ])('reads %s as %s', (code, status, kind) => {
    expect(groupHoldProblemOf(problem(status, code))).toBe(kind);
  });

  it('reads a 429 first and anything else as other', () => {
    expect(groupHoldProblemOf(problem(429, 'tutoring.rate_limited'))).toBe('rateLimited');
    expect(groupHoldProblemOf(problem(500, 'x'))).toBe('other');
    expect(groupHoldProblemOf(new Error('x'))).toBe('other');
  });

  it('sends a full, closed or vanished time back to the times (read again) and opens the notice', () => {
    expect(groupSendsBackToTimes('sectionFull')).toBe(true);
    expect(groupSendsBackToTimes('closed')).toBe(true);
    expect(groupSendsBackToTimes('gone')).toBe(true);
    expect(groupSendsBackToTimes('notEligible')).toBe(false);
    expect(enrolStateAfter({ ok: true })).toBe('held');
    expect(enrolStateAfter({ ok: false, error: problem(409, 'tutoring.family_notice_required') })).toBe('notice');
    expect(enrolStateAfter({ ok: false, error: problem(409, 'tutoring.section_full') })).toBe('times');
    expect(enrolStateAfter({ ok: false, error: problem(422, 'tutoring.learner_not_eligible') })).toBe('form');
  });

  it('finds the enrolment that already holds the place', () => {
    const list = [
      { id: 'old', sectionId: 'x', status: 'CANCELLED' as const },
      { id: 'live', sectionId: 'x', status: 'HELD' as const },
      { id: 'other', sectionId: 'y', status: 'CONFIRMED' as const },
    ];
    expect(enrolmentInSection(list, 'x')).toBe('live');
    expect(enrolmentInSection(list, 'z')).toBeUndefined();
  });
});

describe('the pay step follows the server, not the phone\'s clock alone', () => {
  const now = Date.parse('2026-12-11T10:00:00Z');
  const held = (over: Record<string, unknown>) => ({ status: 'HELD' as const, holdExpiresAt: '2026-12-11T10:10:00Z', capabilities: { canPay: true }, ...over });

  it('pays while a held place has time left and canPay', () => {
    expect(groupPayStepOf(held({}), now)).toBe('pay');
  });

  it('is "checking" (never a success, never "nothing charged") when canPay is false or the countdown ran out on this phone', () => {
    expect(groupPayStepOf(held({ capabilities: { canPay: false } }), now)).toBe('checking');
    expect(groupPayStepOf(held({ holdExpiresAt: '2026-12-11T09:59:59Z' }), now)).toBe('checking');
    expect(groupPayStepOf(held({ holdExpiresAt: undefined }), now)).toBe('checking');
  });

  it('says "expired" only for the API\'s EXPIRED', () => {
    expect(groupPayStepOf({ status: 'EXPIRED' }, now)).toBe('expired');
    expect(groupPayStepOf(held({ holdExpiresAt: '2026-12-11T09:00:00Z' }), now)).not.toBe('expired');
  });

  it('knows a paid and an ended place', () => {
    expect(groupPayStepOf({ status: 'CONFIRMED' }, now)).toBe('paid');
    expect(groupPayStepOf({ status: 'COMPLETED' }, now)).toBe('paid');
    expect(groupPayStepOf({ status: 'CANCELLED' }, now)).toBe('over');
    expect(groupPayStepOf({ status: 'REFUNDED' }, now)).toBe('over');
  });

  it('has a tone for each status', () => {
    expect(enrolmentTone('CONFIRMED')).toBe('good');
    expect(enrolmentTone('CANCELLED')).toBe('bad');
    expect(enrolmentTone('HELD')).toBe('neutral');
  });
});

describe('Join follows the API\'s canJoin', () => {
  const now = Date.parse('2026-12-15T12:55:00Z');
  const session = (over: Partial<GroupSession>): GroupSession => ({ status: 'SCHEDULED', paid: true, joinOpensAt: '2026-12-15T12:50:00Z', endsAt: '2026-12-15T14:00:00Z', ...over });

  it('opens when canJoin is true, even before the phone\'s clock says the window opened', () => {
    expect(sessionJoinState(session({ canJoin: true, joinOpensAt: '2026-12-15T13:30:00Z' }), now)).toBe('open');
  });

  it('waits when canJoin is false, even when the phone\'s clock is past joinOpensAt (the clock never wins)', () => {
    expect(sessionJoinState(session({ canJoin: false }), now)).toBe('later');
  });

  it('falls back to the clock only when the flag is absent', () => {
    expect(sessionJoinState(session({}), now)).toBe('open');
    expect(sessionJoinState(session({ joinOpensAt: '2026-12-15T13:30:00Z' }), now)).toBe('later');
    expect(sessionJoinState(session({ joinOpensAt: undefined }), now)).toBe('later');
  });

  it('never opens a class that is over, cancelled, not scheduled or not paid for by this enrolment', () => {
    expect(sessionJoinState(session({ canJoin: true }), Date.parse('2026-12-15T14:00:00Z'))).toBe('closed');
    expect(sessionJoinState(session({ canJoin: true, status: 'CANCELLED' }), now)).toBe('closed');
    expect(sessionJoinState(session({ canJoin: true, status: 'COMPLETED' }), now)).toBe('closed');
    expect(sessionJoinState(session({ canJoin: true, paid: false }), now)).toBe('closed');
  });

  it('reads the enrolment again while a window is about to open and the answer still says not yet', () => {
    expect(sessionsNeedRefresh([session({ canJoin: false })], now)).toBe(true);
    expect(sessionsNeedRefresh([session({ canJoin: false })], Date.parse('2026-12-15T12:49:30Z'))).toBe(true);
    expect(sessionsNeedRefresh([session({ canJoin: false })], Date.parse('2026-12-15T12:48:00Z'))).toBe(false);
    expect(sessionsNeedRefresh([session({ canJoin: false })], Date.parse('2026-12-15T12:30:00Z'))).toBe(false);
    expect(sessionsNeedRefresh([session({ canJoin: true })], now)).toBe(false);
    expect(sessionsNeedRefresh([session({ canJoin: false, paid: false })], now)).toBe(false);
    expect(sessionsNeedRefresh([session({ canJoin: false })], Date.parse('2026-12-15T14:10:00Z'))).toBe(false);
  });

  it('finds the next paid class and counts the taught ones', () => {
    const list = [
      session({ id: '1', seq: 1, status: 'COMPLETED', startsAt: '2026-12-08T13:00:00Z', endsAt: '2026-12-08T14:00:00Z' }),
      session({ id: '2', seq: 2, startsAt: '2026-12-15T13:00:00Z' }),
      session({ id: '3', seq: 3, startsAt: '2026-12-22T13:00:00Z' }),
      session({ id: '4', seq: 4, paid: false, status: 'CANCELLED', startsAt: '2026-12-29T13:00:00Z' }),
    ];
    expect(nextSessionOf(list, now)?.id).toBe('2');
    expect(sessionProgress(list)).toEqual({ done: 1, total: 3 });
    expect(nextSessionOf([], now)).toBeUndefined();
  });

  it('reads a refused join', () => {
    expect(groupJoinProblemOf(problem(409, 'classroom.join_not_open'))).toBe('notOpen');
    expect(groupJoinProblemOf(problem(409, 'classroom.join_closed'))).toBe('closed');
    expect(groupJoinProblemOf(problem(409, 'tutoring.not_joinable'))).toBe('notJoinable');
    expect(groupJoinProblemOf(problem(503, 'x'))).toBe('unavailable');
    expect(groupJoinProblemOf(problem(429, 'x'))).toBe('rateLimited');
  });
});

describe('refunds', () => {
  it('names the state of each refund row and never sums them', () => {
    expect(refundStateOf('REQUESTED')).toBe('owed');
    expect(refundStateOf('APPROVED')).toBe('approved');
    expect(refundStateOf('RECORDED')).toBe('returned');
    expect(refundStateOf('SOMETHING')).toBeNull();
  });

  it('says what would come back only when the API sent a figure above zero', () => {
    expect(refundIfCancelled({ capabilities: { refundIfCancelledNowMinor: 12_000 } })).toBe(12_000);
    expect(refundIfCancelled({ capabilities: { refundIfCancelledNowMinor: 0 } })).toBeUndefined();
    expect(refundIfCancelled({ capabilities: undefined })).toBeUndefined();
  });

  it('knows the disabled switch', () => {
    expect(isGroupsDisabled(problem(403, 'tutoring.group_classes_disabled'))).toBe(true);
    expect(isGroupsDisabled(problem(403, 'other'))).toBe(false);
    expect(isGroupsDisabled(problem(404, 'tutoring.group_classes_disabled'))).toBe(false);
  });
});

describe('the tutor\'s class form (D64)', () => {
  const valid = { ...EMPTY_CLASS, title: 'Algebra', description: 'Weekly practice', subjectId: A, audience: 'CHILDREN' as const, childGroups: ['LOWER_SECONDARY' as const], price: '12.50', minutes: '60' };

  it('sends exactly ADULT or children\'s groups only, never mixed and never empty', () => {
    expect(audienceGroups({ audience: 'ADULTS', childGroups: ['PRIMARY'] })).toEqual(['ADULT']);
    expect(audienceGroups({ audience: 'CHILDREN', childGroups: ['UPPER_SECONDARY', 'PRIMARY'] })).toEqual(['PRIMARY', 'UPPER_SECONDARY']);
    expect(audienceGroups({ audience: 'CHILDREN', childGroups: [] })).toEqual([]);
  });

  it('refuses a class for children with no age group', () => {
    expect(classProblems({ ...valid, childGroups: [] }, 2, [30, 60])).toContain('ageGroupsRequired');
    expect(classProblems({ ...valid, audience: 'ADULTS', childGroups: [] }, 2, [30, 60])).toEqual([]);
    expect(classProblems(valid, 2, [30, 60])).toEqual([]);
  });

  it('checks every field', () => {
    expect(classProblems({ ...valid, title: 'ab' }, 2, [60])).toContain('titleShort');
    expect(classProblems({ ...valid, title: 'a'.repeat(81) }, 2, [60])).toContain('titleLong');
    expect(classProblems({ ...valid, description: '  ' }, 2, [60])).toContain('descriptionRequired');
    expect(classProblems({ ...valid, subjectId: '' }, 2, [60])).toContain('subjectRequired');
    expect(classProblems({ ...valid, price: '0' }, 2, [60])).toContain('priceInvalid');
    expect(classProblems({ ...valid, price: '' }, 2, [60])).toContain('priceInvalid');
    expect(classProblems(valid, undefined, [60])).toContain('priceInvalid');
    expect(classProblems({ ...valid, minutes: '45' }, 2, [30, 60])).toContain('minutesRequired');
    expect(classProblems({ ...valid, minLearners: '5', maxLearners: '3' }, 2, [60])).toContain('learnersOrder');
    expect(classProblems({ ...valid, maxLearners: '51' }, 2, [60])).toContain('learnersInvalid');
    expect(classProblems({ ...valid, minLearners: '0' }, 2, [60])).toContain('learnersInvalid');
  });

  it('builds the create body in minor units with the picture only when there is one', () => {
    expect(toClassCreate(valid, 2)).toEqual({
      title: 'Algebra',
      description: 'Weekly practice',
      subjectId: A,
      mediaFormat: 'VIDEO',
      ageGroups: ['LOWER_SECONDARY'],
      pricePerSessionMinor: 1250,
      sessionMinutes: 60,
      minLearners: 2,
      maxLearners: 8,
    });
    expect(toClassCreate({ ...valid, imageMediaId: B }, 2).imageMediaId).toBe(B);
  });

  const mine: ClassMine = { id: A, title: 'Algebra', description: 'Weekly practice', subjectId: A, mediaFormat: 'VIDEO', ageGroups: ['LOWER_SECONDARY'], pricePerSessionMinor: 1250, sessionMinutes: 60, minLearners: 2, maxLearners: 8, status: 'PUBLISHED' };

  it('turns an existing class into a form and back to nothing', () => {
    const draft = draftOfClass(mine, 'KES', 2);
    expect(draft).toMatchObject({ title: 'Algebra', audience: 'CHILDREN', childGroups: ['LOWER_SECONDARY'], price: '12.50', minutes: '60', minLearners: '2', maxLearners: '8' });
    expect(toClassUpdate(draft, mine, 2)).toBeNull();
    expect(draftOfClass({ ...mine, ageGroups: ['ADULT'] }, 'KES', 2)).toMatchObject({ audience: 'ADULTS', childGroups: [] });
  });

  it('sends only what changed and says when the words or the picture return the class to review', () => {
    const draft = draftOfClass(mine, 'KES', 2);
    const price = toClassUpdate({ ...draft, price: '15' }, mine, 2);
    expect(price).toEqual({ pricePerSessionMinor: 1500 });
    expect(returnsToReview(price)).toBe(false);
    const words = toClassUpdate({ ...draft, title: 'Algebra 2' }, mine, 2);
    expect(words).toEqual({ title: 'Algebra 2' });
    expect(returnsToReview(words)).toBe(true);
    const audience = toClassUpdate({ ...draft, audience: 'ADULTS', childGroups: [] }, mine, 2);
    expect(audience).toEqual({ ageGroups: ['ADULT'] });
    expect(returnsToReview(toClassUpdate({ ...draft, imageMediaId: B }, mine, 2))).toBe(true);
    expect(toClassUpdate({ ...draft, imageMediaId: '' }, { ...mine, imageMediaId: B }, 2)).toEqual({ removeImage: true });
    expect(returnsToReview(null)).toBe(false);
  });

  it('allows the actions the class\'s status allows', () => {
    expect(classActions('DRAFT')).toEqual({ edit: true, submit: true, archive: true, addSection: true });
    expect(classActions('PUBLISHED')).toEqual({ edit: true, submit: false, archive: true, addSection: true });
    expect(classActions('ARCHIVED')).toEqual({ edit: false, submit: false, archive: false, addSection: false });
  });
});

describe('the tutor\'s weekly-time form', () => {
  const zone = 'Africa/Nairobi';
  const today = '2026-12-11';
  const now = Date.parse('2026-12-11T08:00:00Z');
  const good = { ...emptySection('2026-12-15'), startTime: '16:00' };

  it('knows the ISO weekday of a date', () => {
    expect(isoDayOfDate('2026-12-15')).toBe(2);
    expect(isoDayOfDate('2026-12-20')).toBe(7);
    expect(isoDayOfDate('2026-02-30')).toBeNull();
    expect(isoDayOfDate('x')).toBeNull();
  });

  it('accepts a good form and checks each part', () => {
    expect(sectionProblems(good, zone, today, now)).toEqual([]);
    expect(sectionProblems({ ...good, startTime: '' }, zone, today, now)).toContain('timeRequired');
    expect(sectionProblems({ ...good, firstSessionOn: '2026-12-10' }, zone, today, now)).toContain('datePast');
    expect(sectionProblems({ ...good, sessionCount: '0' }, zone, today, now)).toContain('countInvalid');
    expect(sectionProblems({ ...good, sessionCount: '53' }, zone, today, now)).toContain('countInvalid');
  });

  it('refuses a deadline that is incomplete, past, or after the first class', () => {
    expect(sectionProblems({ ...good, deadlineDate: '2026-12-14' }, zone, today, now)).toContain('deadlineIncomplete');
    expect(sectionProblems({ ...good, deadlineDate: '2026-12-10', deadlineTime: '10:00' }, zone, today, now)).toContain('deadlinePast');
    expect(sectionProblems({ ...good, deadlineDate: '2026-12-15', deadlineTime: '16:15' }, zone, today, now)).toContain('deadlineAfterFirst');
    expect(sectionProblems({ ...good, deadlineDate: '2026-12-14', deadlineTime: '16:00' }, zone, today, now)).toEqual([]);
  });

  it('refuses a wall-clock time a clock change skips', () => {
    // 2026-03-08 02:30 does not exist in New York (spring forward).
    expect(sectionProblems({ ...emptySection('2026-03-08'), startTime: '02:30' }, 'America/New_York', '2026-03-01', Date.parse('2026-03-01T12:00:00Z'))).toContain('timeInvalid');
  });

  it('builds the body with the weekday of the first date, the zone named and the deadline as an instant', () => {
    expect(toSectionCreate(good, zone)).toEqual({ dayOfWeek: 2, startTime: '16:00', firstSessionOn: '2026-12-15', sessionCount: 4, timeZone: zone });
    expect(toSectionCreate({ ...good, deadlineDate: '2026-12-14', deadlineTime: '16:00' }, zone).enrolmentDeadline).toBe('2026-12-14T13:00:00.000Z');
  });

  it('moves a deadline to an instant in the zone, or to nothing when it does not exist', () => {
    expect(movedDeadline('2026-12-14', '16:00', zone)).toBe('2026-12-14T13:00:00.000Z');
    expect(movedDeadline('', '16:00', zone)).toBeNull();
    expect(deadlineParts('2026-12-14T13:00:00.000Z', zone)).toEqual({ date: '2026-12-14', time: '16:00' });
    expect(deadlineParts(undefined, zone)).toEqual({ date: '', time: '' });
  });

  it('turns a draft time into a form', () => {
    expect(draftOfSection({ firstSessionOn: '2026-12-15', startTime: '16:00:00', sessionCount: 6, enrolmentDeadline: '2026-12-14T13:00:00Z' }, zone, today)).toEqual({ firstSessionOn: '2026-12-15', startTime: '16:00', sessionCount: '6', deadlineDate: '2026-12-14', deadlineTime: '16:00' });
  });

  it('offers publish and edit to a draft, the deadline move and cancel by the API\'s flags', () => {
    expect(sectionActions({ status: 'DRAFT', canCancel: false, deadlineMovable: false })).toEqual({ publish: true, moveDeadline: false, cancel: false });
    expect(sectionActions({ status: 'OPEN', canCancel: true, deadlineMovable: true })).toEqual({ publish: false, moveDeadline: true, cancel: true });
    expect(sectionActions({ status: 'OPEN', canCancel: true, deadlineMovable: false }).moveDeadline).toBe(false);
  });

  it('starts a class only from the API\'s canJoin', () => {
    expect(mayStart({ status: 'SCHEDULED', canJoin: true })).toBe(true);
    expect(mayStart({ status: 'SCHEDULED', canJoin: false })).toBe(false);
    expect(mayStart({ status: 'COMPLETED', canJoin: true })).toBe(false);
    expect(sectionNeedsRefresh([{ status: 'SCHEDULED', canJoin: false, joinOpensAt: '2026-12-15T12:50:00Z', endsAt: '2026-12-15T14:00:00Z' }], Date.parse('2026-12-15T12:55:00Z'))).toBe(true);
  });

  it('counts the roster and finds who attended', () => {
    expect(rosterCounts([{ status: 'CONFIRMED' }, { status: 'COMPLETED' }, { status: 'HELD' }, { status: 'CANCELLED' }])).toEqual({ paid: 2, held: 1 });
    expect(attended({ attendedSessions: [1, 3] }, 3)).toBe(true);
    expect(attended({ attendedSessions: [1, 3] }, 2)).toBe(false);
    expect(attended({}, 1)).toBe(false);
  });
});

describe('the class picture\'s upload target', () => {
  it('is GROUP_CLASS in the tutor\'s own USER context, and nothing before their id is known', () => {
    expect(classImageTarget(A)).toEqual({ purpose: 'GROUP_CLASS', context: { type: 'USER', id: A } });
    expect(classImageTarget(undefined)).toBeNull();
    expect(classImageTarget('not-an-id')).toBeNull();
  });
});

describe('a payment and its enrolment', () => {
  it('belong together only when the payable is this enrolment', () => {
    expect(paymentIsForEnrolment({ payableType: 'GROUP_ENROLMENT', payableId: A }, A)).toBe(true);
    expect(paymentIsForEnrolment({ payableType: 'GROUP_ENROLMENT', payableId: B }, A)).toBe(false);
    expect(paymentIsForEnrolment({ payableType: 'TUTORING_BOOKING', payableId: A }, A)).toBe(false);
    expect(paymentIsForEnrolment({}, A)).toBe(false);
  });

  it('watches an EXPIRED enrolment with a payment for a while, never one without or a long-ended one', () => {
    const ended = Date.parse('2026-12-11T10:00:00Z');
    const e = { status: 'EXPIRED' as const, paymentId: A, holdExpiresAt: '2026-12-11T10:00:00Z' };
    expect(expiredNeedsWatch(e, ended + 60_000)).toBe(true);
    expect(expiredNeedsWatch(e, ended + EXPIRED_WATCH_MS)).toBe(false);
    expect(expiredNeedsWatch({ ...e, paymentId: undefined }, ended + 60_000)).toBe(false);
    expect(expiredNeedsWatch({ ...e, status: 'HELD' as never }, ended + 60_000)).toBe(false);
  });

  it('gives an unknown status no label of a known one (never "Place held")', () => {
    expect(knownEnrolmentStatus('HELD')).toBe('HELD');
    expect(knownEnrolmentStatus('SOMETHING_NEW')).toBeNull();
    expect(knownEnrolmentStatus(undefined)).toBeNull();
    expect(enrolmentTone(null)).toBe('neutral');
  });
});

describe('the reason a reviewer gave for returning a class to its draft (D67)', () => {
  it('knows the codes of the API and answers the generic one for any other', () => {
    expect(knownReviewReason('IMAGE_NOT_ACCEPTED')).toBe('IMAGE_NOT_ACCEPTED');
    expect(knownReviewReason('INCOMPLETE')).toBe('INCOMPLETE');
    expect(knownReviewReason('SOMETHING_NEW')).toBe('OTHER');
    expect(knownReviewReason(undefined)).toBe('OTHER');
  });
});
