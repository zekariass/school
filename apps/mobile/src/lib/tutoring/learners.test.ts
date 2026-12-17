import { describe, expect, it } from 'vitest';

import { EMPTY_LEARNER, createBody, draftOf, hasProblems, learnerProblems, mayAddLearner, mayChangeLearner, mayDeleteLearner, monthNames, splitLearners, updateBody } from './learners';
import type { Learner } from './types';

const now = { year: 2026, month: 12 };
const draft = { firstName: ' Sara ', birthMonth: '5', birthYear: '2016', gradeLevelId: '' };

describe('the learner form', () => {
  it('accepts a first name, a month and a year', () => {
    expect(hasProblems(learnerProblems(draft, now))).toBe(false);
  });

  it('refuses an empty or long name, a bad month and a bad year, each beside its field', () => {
    expect(learnerProblems({ ...EMPTY_LEARNER }, now)).toEqual({ firstName: 'nameRequired', birthMonth: 'monthInvalid', birthYear: 'yearInvalid' });
    expect(learnerProblems({ ...draft, firstName: 'x'.repeat(41) }, now).firstName).toBe('nameLong');
    expect(learnerProblems({ ...draft, birthMonth: '13' }, now).birthMonth).toBe('monthInvalid');
    expect(learnerProblems({ ...draft, birthYear: '201' }, now).birthYear).toBe('yearInvalid');
    expect(learnerProblems({ ...draft, birthYear: '1990' }, now).birthYear).toBe('yearInvalid');
    expect(learnerProblems({ ...draft, birthYear: '2027' }, now).birthYear).toBe('yearInvalid');
  });

  it('refuses a birth month that has not come yet', () => {
    expect(learnerProblems({ ...draft, birthYear: '2026', birthMonth: '12' }, now)).toEqual({});
    expect(learnerProblems({ ...draft, birthYear: '2026', birthMonth: '1' }, { year: 2026, month: 3 })).toEqual({});
    expect(learnerProblems({ ...draft, birthYear: '2026', birthMonth: '4' }, { year: 2026, month: 3 })).toEqual({ birthMonth: 'future' });
  });

  it('counts the characters of a name, not its code units', () => {
    expect(learnerProblems({ ...draft, firstName: 'ሰ'.repeat(40) }, now).firstName).toBeUndefined();
  });
});

describe('what is sent', () => {
  it('adds a child with the three things asked and nothing else', () => {
    expect(createBody(draft)).toEqual({ kind: 'OWN', firstName: 'Sara', birthMonth: 5, birthYear: 2016 });
    expect(createBody({ ...draft, gradeLevelId: 'g' })).toEqual({ kind: 'OWN', firstName: 'Sara', birthMonth: 5, birthYear: 2016, gradeLevelId: 'g' });
  });

  const saved: Learner = { id: 'l', kind: 'OWN', firstName: 'Sara', birthMonth: 5, birthYear: 2016, grade: { id: 'g' } };

  it('changes only what differs, and clears a removed grade', () => {
    expect(updateBody(draftOf(saved), saved)).toBeNull();
    expect(updateBody({ ...draftOf(saved), firstName: 'Sarah ' }, saved)).toEqual({ firstName: 'Sarah' });
    expect(updateBody({ ...draftOf(saved), birthMonth: '6', birthYear: '2015' }, saved)).toEqual({ birthMonth: 6, birthYear: 2015 });
    expect(updateBody({ ...draftOf(saved), gradeLevelId: '' }, saved)).toEqual({ clearGradeLevel: true });
    expect(updateBody({ ...draftOf(saved), gradeLevelId: 'h' }, saved)).toEqual({ gradeLevelId: 'h' });
  });
});

describe('the month choice', () => {
  it('has twelve months, valued 1 to 12', () => {
    const months = monthNames('en');
    expect(months).toHaveLength(12);
    expect(months[0]).toEqual({ value: '1', label: 'January' });
    expect(months[11]!.value).toBe('12');
  });
});

describe('the list', () => {
  const list: Learner[] = [{ kind: 'OWN', id: '1' }, { kind: 'LINKED', id: '2' }, { kind: 'SELF', id: '3' }, { kind: 'OWN', id: '4' }];

  it('is split by kind in the API\'s order', () => {
    const groups = splitLearners(list);
    expect(groups.own.map((l) => l.id)).toEqual(['1', '4']);
    expect(groups.linked.map((l) => l.id)).toEqual(['2']);
    expect(groups.self.map((l) => l.id)).toEqual(['3']);
    expect(splitLearners(undefined)).toEqual({ self: [], linked: [], own: [] });
  });

  it('lets a child be added below ten, changed only if added by the adult, removed unless linked', () => {
    expect(mayAddLearner(list)).toBe(true);
    expect(mayAddLearner(Array.from({ length: 10 }, () => ({ kind: 'OWN' as const })))).toBe(false);
    expect(mayChangeLearner({ kind: 'OWN' })).toBe(true);
    expect(mayChangeLearner({ kind: 'LINKED' })).toBe(false);
    expect(mayChangeLearner({ kind: 'SELF' })).toBe(false);
    expect(mayDeleteLearner({ kind: 'LINKED' })).toBe(false);
    expect(mayDeleteLearner({ kind: 'OWN' })).toBe(true);
  });
});
