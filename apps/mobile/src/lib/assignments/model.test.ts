import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { failureText } from './labels';
import {
  dueState,
  editableDraft,
  flattenAssignments,
  flattenEntries,
  handInMode,
  inGroup,
  isFeatureOff,
  isNothingHere,
  latestFeedback,
  listState,
  mergeRoster,
  needsConnection,
  phoneCanHandIn,
  rosterActions,
  studentRefs,
  summarizeRoster,
  viewerOf,
  workGroup,
} from './model';
import type { Assignment, RosterEntry, StudentEntry, Submission } from './types';

const submission = (over: Partial<Submission> = {}): Submission =>
  ({ id: 's1', assignmentId: 'a1', studentId: 'st1', status: 'SUBMITTED', files: [], capabilities: {}, createdAt: '2026-12-01T08:00:00Z', ...over }) as Submission;

const assignment = (over: Partial<Assignment> = {}): Assignment =>
  ({
    id: 'a1',
    schoolId: 'sc1',
    classId: 'c1',
    title: 'Fractions',
    status: 'PUBLISHED',
    assignmentType: 'HOMEWORK',
    submissionTypes: ['TEXT', 'PHOTO'],
    acceptingSubmissions: true,
    capabilities: { canSubmit: true },
    files: [],
    createdAt: '2026-12-01T08:00:00Z',
    createdBy: 'u1',
    ...over,
  }) as Assignment;

const entry = (id: string, latest?: Submission): StudentEntry => ({ assignment: assignment({ id }), ...(latest ? { latest } : {}) });

describe('failures', () => {
  it('tells "no answer" from an answer', () => {
    expect(needsConnection(new ApiRequestError(undefined))).toBe(true);
    expect(needsConnection(new ApiRequestError(500))).toBe(false);
    expect(needsConnection(new Error('x'))).toBe(false);
  });
  it('knows the switch being off and "nothing here"', () => {
    const off = new ApiRequestError(403, { code: 'assignments.feature_disabled' } as never);
    expect(isFeatureOff(off)).toBe(true);
    expect(isFeatureOff(new ApiRequestError(403, { code: 'assignments.not_allowed' } as never))).toBe(false);
    expect(isNothingHere(new ApiRequestError(404))).toBe(true);
    expect(isNothingHere(new ApiRequestError(500))).toBe(false);
  });
  it('names the state of a list screen: an old copy is never shown', () => {
    const base = { isPending: false, isError: false, error: null, fetchStatus: 'idle' as const, hasItems: false };
    expect(listState({ ...base, hasItems: true })).toBe('ready');
    expect(listState({ ...base, isPending: true, fetchStatus: 'fetching' })).toBe('loading');
    expect(listState({ ...base, isPending: true, fetchStatus: 'paused' })).toBe('offline');
    expect(listState({ ...base, isError: true, error: new ApiRequestError(undefined) })).toBe('offline');
    expect(listState({ ...base, isError: true, error: new ApiRequestError(403, { code: 'assignments.feature_disabled' } as never) })).toBe('off');
    expect(listState({ ...base, isError: true, error: new ApiRequestError(500) })).toBe('error');
    expect(listState(base)).toBe('empty');
  });
  it('words a failure: the API sentence, the plain upload sentence, else a generic one (never what a scanner found)', () => {
    expect(failureText({ detail: 'The deadline has passed.' })).toEqual({ kind: 'detail', text: 'The deadline has passed.' });
    expect(failureText({ code: 'upload.quarantined', detail: 'Eicar-Test-Signature' })).toEqual({ kind: 'key', key: 'media.errors.quarantined' });
    expect(failureText({ code: 'upload.rejected' })).toEqual({ kind: 'key', key: 'media.errors.rejected' });
    expect(failureText({ code: 'upload.unknown' })).toEqual({ kind: 'key', key: 'mobile.assignments.outbox.failed' });
    expect(failureText(undefined)).toEqual({ kind: 'key', key: 'mobile.assignments.outbox.failed' });
  });
});

describe('what a student sees', () => {
  it('groups work by the latest attempt: to do, waiting for the teacher, done', () => {
    expect(workGroup(entry('a'))).toBe('todo');
    expect(workGroup(entry('a', submission({ status: 'DRAFT' })))).toBe('todo');
    expect(workGroup(entry('a', submission({ status: 'RESUBMIT_REQUESTED' })))).toBe('todo');
    expect(workGroup(entry('a', submission({ status: 'SUBMITTED' })))).toBe('waiting');
    for (const status of ['RETURNED', 'EXCUSED', 'MISSING'] as const) expect(workGroup(entry('a', submission({ status })))).toBe('done');
    const all = [entry('a'), entry('b', submission({ status: 'SUBMITTED' })), entry('c', submission({ status: 'RETURNED' }))];
    expect(inGroup(all, 'todo').map((e) => e.assignment.id)).toEqual(['a']);
    expect(inGroup(all, 'waiting').map((e) => e.assignment.id)).toEqual(['b']);
    expect(inGroup(all, 'done').map((e) => e.assignment.id)).toEqual(['c']);
  });

  it('says how near a deadline is, for the badge only', () => {
    const now = new Date('2026-12-02T10:00:00Z');
    expect(dueState(undefined, now)).toBe('none');
    expect(dueState('nonsense', now)).toBe('none');
    expect(dueState('2026-12-02T09:00:00Z', now)).toBe('overdue');
    expect(dueState('2026-12-03T09:00:00Z', now)).toBe('soon');
    expect(dueState('2026-12-09T09:00:00Z', now)).toBe('later');
  });

  it('lists an assignment once even when two pages carry it', () => {
    const pages = [{ items: [entry('a'), entry('b')] }, { items: [entry('b'), entry('c')] }];
    expect(flattenEntries(pages).map((e) => e.assignment.id)).toEqual(['a', 'b', 'c']);
    expect(flattenAssignments([{ items: [assignment({ id: 'x' })] }, { items: [assignment({ id: 'x' }), assignment({ id: 'y' })] }]).map((a) => a.id)).toEqual(['x', 'y']);
    expect(flattenEntries(undefined)).toEqual([]);
  });
});

describe('what the phone can hand in', () => {
  it('takes words or pictures, not a PDF alone', () => {
    expect(phoneCanHandIn(['TEXT'])).toBe(true);
    expect(phoneCanHandIn(['PHOTO'])).toBe(true);
    expect(phoneCanHandIn(['FILE'])).toBe(false);
    expect(phoneCanHandIn(['FILE', 'PHOTO'])).toBe(true);
  });

  it('offers a first attempt from the API flags, never from a role', () => {
    expect(handInMode(assignment(), [])).toBe('start');
    expect(handInMode(assignment({ capabilities: { canSubmit: false } }), [])).toBeNull();
    expect(handInMode(assignment({ acceptingSubmissions: false }), [])).toBeNull();
    expect(handInMode(assignment({ submissionTypes: ['FILE'] }), [])).toBeNull();
  });

  it('uses canStartAttempt when the list said so', () => {
    expect(handInMode(assignment(), [], false)).toBeNull();
    expect(handInMode(assignment(), [], true)).toBe('start');
  });

  it('finishes an editable draft, starts again only after a requested resubmission, and nothing after a hand-in', () => {
    const draft = submission({ status: 'DRAFT', capabilities: { canEdit: true } });
    expect(handInMode(assignment(), [draft])).toBe('continue');
    expect(editableDraft([draft])).toBe(draft);
    expect(editableDraft([submission({ status: 'DRAFT', capabilities: {} })])).toBeUndefined();
    expect(handInMode(assignment(), [submission({ status: 'SUBMITTED' })])).toBeNull();
    expect(handInMode(assignment(), [submission({ status: 'RETURNED' })])).toBeNull();
    expect(handInMode(assignment(), [submission({ status: 'RESUBMIT_REQUESTED' })])).toBe('start');
  });

  it('finds the newest feedback', () => {
    const attempts = [submission({ id: '1', feedback: 'first' }), submission({ id: '2' }), submission({ id: '3', feedback: 'third' }), submission({ id: '4' })];
    expect(latestFeedback(attempts)?.id).toBe('3');
    expect(latestFeedback([submission()])).toBeUndefined();
  });
});

describe('whose page it is', () => {
  const child = { studentId: 'k1', givenName: 'Abebe', displayName: 'Abebe Kebede', schools: [{ schoolId: 'sc1' }], permissions: { canViewAcademics: true } };
  it('is a reviewing teacher when the assignment says the caller reviews', () => {
    expect(viewerOf(assignment({ capabilities: { canReview: true } }), [{ type: 'TEACHER', schoolId: 'sc1' }], [])).toEqual({ kind: 'teacher' });
  });
  it('is the student of the school', () => {
    expect(viewerOf(assignment(), [{ type: 'STUDENT', schoolId: 'sc1', studentId: 'st1' }], [])).toEqual({ kind: 'student', studentId: 'st1' });
    expect(viewerOf(assignment(), [{ type: 'STUDENT', schoolId: 'other', studentId: 'st9' }], [])).toEqual({ kind: 'reader' });
  });
  it('is a guardian with the children of that school whose link allows academics', () => {
    const other = { ...child, studentId: 'k2', schools: [{ schoolId: 'elsewhere' }] };
    const noAcademics = { ...child, studentId: 'k3', permissions: { canViewAcademics: false } };
    expect(viewerOf(assignment(), [], [child, other, noAcademics])).toEqual({ kind: 'guardian', children: [{ studentId: 'k1', name: 'Abebe' }] });
  });
  it('is only a reader otherwise', () => {
    expect(viewerOf(assignment(), [{ type: 'STAFF', schoolId: 'sc1' }], undefined)).toEqual({ kind: 'reader' });
  });
});

describe('the schools of a student', () => {
  it('lists each school once with the student id', () => {
    expect(
      studentRefs([
        { type: 'STUDENT', schoolId: 'a', schoolName: 'A', studentId: 's1' },
        { type: 'STUDENT', schoolId: 'a', schoolName: 'A', studentId: 's1' },
        { type: 'TEACHER', schoolId: 'b', schoolName: 'B' },
        { type: 'STUDENT', schoolId: 'c', schoolName: 'C' },
        { type: 'STUDENT', schoolId: 'd', schoolName: 'D', studentId: 's4' },
      ]),
    ).toEqual([
      { schoolId: 'a', schoolName: 'A', studentId: 's1' },
      { schoolId: 'd', schoolName: 'D', studentId: 's4' },
    ]);
  });
});

describe('the roster of a teacher', () => {
  const row = (studentId: string, state: string, latest?: Submission): RosterEntry => ({ studentId, state, ...(latest ? { latest } : {}) }) as RosterEntry;

  it('counts the states', () => {
    const rows = [row('1', 'NOT_STARTED'), row('2', 'SUBMITTED'), row('3', 'SUBMITTED'), row('4', 'RETURNED'), row('5', 'RESUBMIT_REQUESTED'), row('6', 'MISSING'), row('7', 'EXCUSED')];
    expect(summarizeRoster(rows)).toEqual({ total: 7, handedIn: 4, toReview: 2, returned: 1, notStarted: 1, excusedOrMissing: 2, resubmit: 1 });
  });

  it('lists a student once across pages', () => {
    expect(mergeRoster([{ items: [row('1', 'SUBMITTED'), row('2', 'SUBMITTED')] }, { items: [row('2', 'SUBMITTED'), row('3', 'SUBMITTED')] }]).map((r) => r.studentId)).toEqual(['1', '2', '3']);
  });

  it('offers actions from the attempt flags', () => {
    expect(rosterActions(row('1', 'NOT_STARTED'))).toEqual({ review: false, mark: true, unmark: false });
    expect(rosterActions(row('2', 'SUBMITTED', submission({ capabilities: { canReview: true, canMark: false } })))).toEqual({ review: true, mark: false, unmark: false });
    expect(rosterActions(row('3', 'SUBMITTED', submission({ capabilities: { canReview: false } })))).toEqual({ review: false, mark: false, unmark: false });
    expect(rosterActions(row('4', 'MISSING', submission({ status: 'MISSING', capabilities: { canMark: true } })))).toEqual({ review: false, mark: false, unmark: true });
    expect(rosterActions(row('5', 'EXCUSED'))).toEqual({ review: false, mark: false, unmark: true });
  });
});
