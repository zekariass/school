import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import {
  buildOverwriteBody,
  buildUpdateBody,
  classifyFailure,
  contentProblems,
  formFromContent,
  missingRequired,
  newRow,
  offersLessonPlans,
  pickLabel,
  planWhen,
  plansScopes,
  problemSections,
  reviewProblem,
  startsNewRevision,
  toContent,
  totalMinutes,
} from './model';
import type { LessonPlanCapabilities, LessonPlanTemplateField } from './types';

const caps = (over: Partial<LessonPlanCapabilities> = {}): LessonPlanCapabilities => ({
  enabled: true,
  canCreate: false,
  canManage: false,
  canReadAll: false,
  canReview: false,
  timetableAvailable: false,
  ...over,
});

// A format the phone has never seen: nothing in the code knows these sections.
const FIELDS: LessonPlanTemplateField[] = [
  { key: 'aim', type: 'TEXT', required: true, maxLength: 20, label: { en: 'Aim', am: 'ዓላማ' } },
  { key: 'steps', type: 'ACTIVITIES', required: true, maxLength: 30, label: { en: 'Steps' } },
  { key: 'after', type: 'LONG_TEXT', required: false, maxLength: 100, label: { en: 'Afterwards' } },
];

const problem = (status: number, code: string, extra: object = {}) =>
  new ApiRequestError(status, { code, status, title: 't', type: 'about:blank', ...extra } as never);

describe('what the phone offers', () => {
  it('offers lesson plans only when the school has them on and the person writes or decides', () => {
    expect(offersLessonPlans(undefined)).toBe(false);
    expect(offersLessonPlans(caps({ enabled: false, canCreate: true }))).toBe(false);
    expect(offersLessonPlans(caps({ canReadAll: true, canManage: true }))).toBe(false);
    expect(offersLessonPlans(caps({ canCreate: true }))).toBe(true);
    expect(offersLessonPlans(caps({ canReview: true }))).toBe(true);
  });

  it('lists follow the capabilities: own plans, the review queue', () => {
    expect(plansScopes(caps({ canCreate: true }))).toEqual(['MINE']);
    expect(plansScopes(caps({ canReview: true }))).toEqual(['TO_REVIEW']);
    expect(plansScopes(caps({ canCreate: true, canReview: true }))).toEqual(['MINE', 'TO_REVIEW']);
    expect(plansScopes(caps({ enabled: false, canCreate: true }))).toEqual([]);
  });

  it('warns before a change that starts a new revision', () => {
    expect(startsNewRevision('DRAFT')).toBe(false);
    for (const status of ['SUBMITTED', 'APPROVED', 'CHANGES_REQUESTED'] as const) expect(startsNewRevision(status)).toBe(true);
    expect(startsNewRevision('ARCHIVED')).toBe(false);
  });

  it('picks a heading in the person’s language, else English, else the first', () => {
    expect(pickLabel({ en: 'Aim', am: 'ዓላማ' }, 'am')).toBe('ዓላማ');
    expect(pickLabel({ en: 'Aim' }, 'am')).toBe('Aim');
    expect(pickLabel({ fr: 'But' }, 'am')).toBe('But');
    expect(pickLabel({ en: 'Aim' }, 'en-GB')).toBe('Aim');
    expect(pickLabel(undefined, 'en')).toBe('');
  });

  it('dates a plan by its day or its week', () => {
    expect(planWhen({ planDate: '2026-12-01' })).toEqual({ kind: 'day', date: '2026-12-01' });
    expect(planWhen({ weekStart: '2026-11-30' })).toEqual({ kind: 'week', date: '2026-11-30' });
    expect(planWhen({})).toBeNull();
  });
});

describe('the sections of an unknown format', () => {
  it('turns what is stored into a form and back, in the format’s order, dropping empty sections', () => {
    const state = formFromContent(FIELDS, { aim: 'Share', steps: [{ description: 'Cut', minutes: 10 }, { description: 'Eat' }] });
    expect(state.texts).toEqual({ aim: 'Share', after: '' });
    expect(state.activities.steps!.map((r) => [r.description, r.minutes])).toEqual([['Cut', '10'], ['Eat', '']]);
    expect(toContent(FIELDS, state)).toEqual({ aim: 'Share', steps: [{ description: 'Cut', minutes: 10 }, { description: 'Eat' }] });
    const empty = formFromContent(FIELDS, {});
    empty.activities.steps = [newRow(), newRow('', ' ')];
    expect(toContent(FIELDS, empty)).toEqual({});
  });

  it('names what the API would refuse, by section', () => {
    const state = formFromContent(FIELDS, { aim: 'x'.repeat(21) });
    state.activities.steps = [newRow('ok', '700')];
    expect(contentProblems(FIELDS, state)).toEqual({ aim: 'tooLong', steps: 'activityMinutes' });
    state.activities.steps = [newRow('', '5')];
    expect(contentProblems(FIELDS, state).steps).toBe('activityDescription');
    state.activities.steps = [newRow('x'.repeat(31), '')];
    expect(contentProblems(FIELDS, state).steps).toBe('tooLong');
    state.activities.steps = Array.from({ length: 31 }, () => newRow('a'));
    expect(contentProblems(FIELDS, state).steps).toBe('tooManyActivities');
  });

  it('finds the required sections still empty', () => {
    expect(missingRequired(FIELDS, {}).map((f) => f.key)).toEqual(['aim', 'steps']);
    expect(missingRequired(FIELDS, { aim: ' ', steps: [{ description: 'a' }] }).map((f) => f.key)).toEqual(['aim']);
    expect(missingRequired(FIELDS, { aim: 'x', steps: [{ description: 'a' }] })).toEqual([]);
  });

  it('adds up the minutes given', () => {
    expect(totalMinutes([{ minutes: 10 }, {}, { minutes: 5 }])).toBe(15);
  });
});

describe('the quick edit body', () => {
  const stored = { content: { aim: 'Share', steps: [{ description: 'Cut', minutes: 10 }] }, version: 7 };

  it('is null when nothing changed, whatever the typing', () => {
    expect(buildUpdateBody(FIELDS, formFromContent(FIELDS, stored.content), stored)).toBeNull();
  });

  it('sends the whole content and the version it was opened on when something changed', () => {
    const state = formFromContent(FIELDS, stored.content);
    state.texts.aim = 'Share fairly';
    expect(buildUpdateBody(FIELDS, state, stored)).toEqual({ version: 7, content: { aim: 'Share fairly', steps: [{ description: 'Cut', minutes: 10 }] } });
  });

  it('sends nothing but the content (the phone never edits the title or the parent)', () => {
    const state = formFromContent(FIELDS, stored.content);
    state.texts.after = 'It went well';
    const body = buildUpdateBody(FIELDS, state, stored)!;
    expect(Object.keys(body).sort()).toEqual(['content', 'version']);
  });

  it('writes over a newer version after a conflict, with that version', () => {
    const state = formFromContent(FIELDS, stored.content);
    state.texts.aim = 'Mine';
    expect(buildOverwriteBody(FIELDS, state, 9)).toEqual({ version: 9, content: { aim: 'Mine', steps: [{ description: 'Cut', minutes: 10 }] } });
  });
});

describe('a decision', () => {
  it('needs a comment to ask for changes, never more than the limit', () => {
    expect(reviewProblem('APPROVED', '')).toBeNull();
    expect(reviewProblem('CHANGES_REQUESTED', '  ')).toBe('commentRequired');
    expect(reviewProblem('CHANGES_REQUESTED', 'More time')).toBeNull();
    expect(reviewProblem('APPROVED', 'x'.repeat(2001))).toBe('commentTooLong');
  });
});

describe('what a refusal is', () => {
  it('tells a lost connection, a version conflict and a newer revision from other refusals', () => {
    expect(classifyFailure(new ApiRequestError(undefined))).toBe('offline');
    expect(classifyFailure(problem(409, 'lesson_plan.version_conflict'))).toBe('versionConflict');
    expect(classifyFailure(problem(409, 'lesson_plan.revision_changed'))).toBe('revisionChanged');
    expect(classifyFailure(problem(409, 'lesson_plan.something_else'))).toBe('other');
    expect(classifyFailure(problem(403, 'lesson_plan.not_author'))).toBe('other');
  });

  it('names the sections a refusal points at', () => {
    expect(problemSections(problem(400, 'lesson_plan.content_too_long', { field: 'aim' }))).toEqual(['aim']);
    expect(problemSections(problem(400, 'lesson_plan.required_missing', { fields: ['aim', 'steps', 3] }))).toEqual(['aim', 'steps']);
    expect(problemSections(new Error('x'))).toEqual([]);
  });
});
