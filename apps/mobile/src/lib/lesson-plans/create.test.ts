import { describe, expect, it } from 'vitest';

import {
  afterClassChange,
  afterLevelChange,
  afterSubjectChange,
  buildCreateBody,
  chosenTemplate,
  classChoices,
  defaultTemplate,
  initialNewPlan,
  mondayOf,
  newPlanProblems,
  parentChoices,
  parentLevel,
  subjectChoices,
  titleProblem,
  weekOf,
  type NewPlanState,
} from './create';
import type { ClassChoice, LessonPlanTemplate, SubjectChoice } from './types';

const filled = (over: Partial<NewPlanState> = {}): NewPlanState => ({ ...initialNewPlan('2027-01-06'), classId: 'c1', subjectId: 's1', title: '  Fractions ', ...over });

describe('the dates of a new plan', () => {
  it('finds the Monday of any day of the week', () => {
    expect(mondayOf('2027-01-04')).toBe('2027-01-04');
    expect(mondayOf('2027-01-06')).toBe('2027-01-04');
    expect(mondayOf('2027-01-10')).toBe('2027-01-04');
    expect(mondayOf('2027-01-11')).toBe('2027-01-11');
    expect(mondayOf('2026-12-31')).toBe('2026-12-28');
  });
  it('answers the week from Monday to Sunday, or nothing for a non-date', () => {
    expect(weekOf('2027-01-06')).toEqual({ from: '2027-01-04', to: '2027-01-10' });
    expect(weekOf('soon')).toBeNull();
  });
});

describe('what a new plan needs', () => {
  it('starts as a daily plan of today', () => {
    expect(initialNewPlan('2027-01-06')).toMatchObject({ planLevel: 'DAILY', planDate: '2027-01-06', weekDate: '2027-01-06', title: '' });
  });
  it('asks for a class, a subject and a title first', () => {
    expect(newPlanProblems(initialNewPlan('2027-01-06'))).toEqual(['classRequired', 'subjectRequired', 'titleRequired']);
    expect(newPlanProblems(filled())).toEqual([]);
  });
  it('asks for what the level takes', () => {
    expect(newPlanProblems(filled({ planLevel: 'TERM' }))).toEqual(['periodRequired']);
    expect(newPlanProblems(filled({ planLevel: 'TERM', academicPeriodId: 'p1' }))).toEqual([]);
    expect(newPlanProblems(filled({ planLevel: 'WEEKLY', weekDate: '' }))).toEqual(['weekRequired']);
    expect(newPlanProblems(filled({ planLevel: 'DAILY', planDate: '' }))).toEqual(['dateRequired']);
    expect(newPlanProblems(filled({ planLevel: 'ANNUAL' }))).toEqual([]);
  });
  it('limits a title to 200 characters, counted as characters', () => {
    expect(titleProblem('   ')).toBe('titleRequired');
    expect(titleProblem('ሀ'.repeat(200))).toBeNull();
    expect(titleProblem('ሀ'.repeat(201))).toBe('titleTooLong');
  });
});

describe('the body of a create', () => {
  it('sends only what the chosen level takes', () => {
    expect(buildCreateBody(filled({ planLevel: 'DAILY' }))).toEqual({ planLevel: 'DAILY', classId: 'c1', subjectId: 's1', title: 'Fractions', planDate: '2027-01-06' });
    expect(buildCreateBody(filled({ planLevel: 'WEEKLY' }))).toEqual({ planLevel: 'WEEKLY', classId: 'c1', subjectId: 's1', title: 'Fractions', weekStart: '2027-01-04' });
    expect(buildCreateBody(filled({ planLevel: 'TERM', academicPeriodId: 'p1' }))).toEqual({ planLevel: 'TERM', classId: 'c1', subjectId: 's1', title: 'Fractions', academicPeriodId: 'p1' });
    expect(buildCreateBody(filled({ planLevel: 'ANNUAL' }))).toEqual({ planLevel: 'ANNUAL', classId: 'c1', subjectId: 's1', title: 'Fractions' });
  });
  it('names a format and a parent only when chosen, and never a parent for an annual plan', () => {
    expect(buildCreateBody(filled({ templateId: 't1', parentPlanId: 'w1' }))).toMatchObject({ templateId: 't1', parentPlanId: 'w1' });
    expect(buildCreateBody(filled())).not.toHaveProperty('templateId');
    expect(buildCreateBody(filled())).not.toHaveProperty('parentPlanId');
    expect(buildCreateBody(filled({ planLevel: 'ANNUAL', parentPlanId: 'x' }))).not.toHaveProperty('parentPlanId');
  });
  it('is the same body for the same choices, so a retry keeps its key', () => {
    expect(JSON.stringify(buildCreateBody(filled()))).toBe(JSON.stringify(buildCreateBody(filled())));
  });
});

describe('the choices', () => {
  it('knows which plan hangs under which', () => {
    expect([parentLevel('ANNUAL'), parentLevel('TERM'), parentLevel('WEEKLY'), parentLevel('DAILY')]).toEqual([null, 'ANNUAL', 'TERM', 'WEEKLY']);
  });
  const cls = (over: Partial<ClassChoice>): ClassChoice => ({ id: 'c', name: 'A', status: 'ACTIVE', subjectIds: ['s1', 's2'], myTeacherRole: 'LEAD', ...over }) as ClassChoice;
  it('offers the active classes the person teaches, never as an assistant', () => {
    const offered = classChoices([cls({ id: 'b', name: 'B' }), cls({ id: 'a', name: 'A' }), cls({ id: 'x', name: 'X', myTeacherRole: 'ASSISTANT' }), cls({ id: 'z', name: 'Z', status: 'ARCHIVED' })]);
    expect(offered.map((c) => c.id)).toEqual(['a', 'b']);
    expect(classChoices(undefined)).toEqual([]);
  });
  it('offers the active subjects of the chosen class', () => {
    const subjects = [
      { id: 's1', name: 'Maths', active: true },
      { id: 's2', name: 'Art', active: false },
      { id: 's3', name: 'Zoology', active: true },
    ] as SubjectChoice[];
    expect(subjectChoices(cls({}), subjects).map((s) => s.id)).toEqual(['s1']);
    expect(subjectChoices(undefined, subjects)).toEqual([]);
  });
  it('offers the live plans one level up, as the API listed them', () => {
    expect(
      parentChoices([
        { id: 'a', title: 'Week 1', status: 'DRAFT' },
        { id: 'b', title: 'Old', status: 'ARCHIVED' },
      ]),
    ).toEqual([{ id: 'a', title: 'Week 1' }]);
  });
  const tpl = (id: string, isDefault: boolean) => ({ id, isDefault, sample: false, name: { en: id } }) as unknown as LessonPlanTemplate;
  it('takes the default format, else the first, and the chosen one when there is one', () => {
    const list = [tpl('a', false), tpl('b', true)];
    expect(defaultTemplate(list)?.id).toBe('b');
    expect(defaultTemplate([tpl('a', false)])?.id).toBe('a');
    expect(defaultTemplate([])).toBeUndefined();
    expect(chosenTemplate(list, 'a')?.id).toBe('a');
    expect(chosenTemplate(list, '')?.id).toBe('b');
    expect(chosenTemplate(list, 'gone')?.id).toBe('b');
  });
});

describe('what a change resets', () => {
  it('a new level clears the format, the parent and the term', () => {
    expect(afterLevelChange(filled({ templateId: 't', parentPlanId: 'p', academicPeriodId: 'q' }), 'WEEKLY')).toMatchObject({ planLevel: 'WEEKLY', templateId: '', parentPlanId: '', academicPeriodId: '', classId: 'c1' });
  });
  it('a new class clears the subject, the parent and the term; a new subject only the parent', () => {
    expect(afterClassChange(filled({ parentPlanId: 'p', academicPeriodId: 'q' }), 'c2')).toMatchObject({ classId: 'c2', subjectId: '', parentPlanId: '', academicPeriodId: '' });
    expect(afterSubjectChange(filled({ parentPlanId: 'p', academicPeriodId: 'q' }), 's2')).toMatchObject({ subjectId: 's2', parentPlanId: '', academicPeriodId: 'q' });
  });
});
