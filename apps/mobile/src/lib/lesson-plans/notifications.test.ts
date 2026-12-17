import { describe, expect, it } from 'vitest';

import { routeForPath } from '@/lib/notifications/routes';

import { lessonPlanRoute, planIdFromPath } from './notifications';

const PLAN = '0b0f2f6e-7c1d-4b43-9a55-3e2a9c1d7f10';
const SCHOOL = '5a1f4d1e-2b7a-4c52-8e3b-9d0c6a7b1e22';
const TEACHER = '/(teacher)/classes';

describe('a lesson-plan notification path', () => {
  it('knows its plan id, and nothing else', () => {
    expect(planIdFromPath(`/lesson-plans/${PLAN}`)).toBe(PLAN);
    expect(planIdFromPath('/lesson-plans')).toBeNull();
    expect(planIdFromPath('/lesson-plans/not-an-id')).toBeNull();
    expect(planIdFromPath(`/lesson-plans/${PLAN}/revisions/1`)).toBeNull();
    expect(planIdFromPath(`/lesson-plans/${PLAN}/../x`)).toBeNull();
  });

  it('opens the plan of a teacher, with the school when the push names it', () => {
    expect(lessonPlanRoute(`/lesson-plans/${PLAN}`, TEACHER, SCHOOL)).toBe(`/lesson-plans/${PLAN}?schoolId=${SCHOOL}`);
    expect(lessonPlanRoute(`/lesson-plans/${PLAN}`, TEACHER, null)).toBe(`/lesson-plans/${PLAN}`);
  });

  it('keeps everybody else where they are: plans are staff-only', () => {
    expect(lessonPlanRoute(`/lesson-plans/${PLAN}`, '/(student)/home', SCHOOL)).toBe('/(student)/home');
    expect(lessonPlanRoute(`/lesson-plans/${PLAN}`, '/(guardian)/home', SCHOOL)).toBe('/(guardian)/home');
    expect(lessonPlanRoute(`/lesson-plans/${PLAN}`, null, SCHOOL)).toBeNull();
  });

  it('leaves other paths to the other screens', () => {
    expect(lessonPlanRoute('/timetable', TEACHER, null)).toBeUndefined();
  });
});

describe('through the app’s notification routing', () => {
  it('opens the plan screen, checks the ids and ignores what is not an id', () => {
    expect(routeForPath(`/lesson-plans/${PLAN}`, TEACHER, { schoolId: SCHOOL })).toBe(`/lesson-plans/${PLAN}?schoolId=${SCHOOL}`);
    expect(routeForPath(`/lesson-plans/${PLAN}`, TEACHER, { body: { schoolId: SCHOOL } })).toBe(`/lesson-plans/${PLAN}?schoolId=${SCHOOL}`);
    expect(routeForPath(`/lesson-plans/${PLAN}`, TEACHER, { schoolId: '../../x' })).toBe(`/lesson-plans/${PLAN}`);
    expect(routeForPath(`/lesson-plans/${PLAN}?x=1#y`, TEACHER)).toBe(`/lesson-plans/${PLAN}`);
    expect(routeForPath('/lesson-plans/abc', TEACHER)).toBeNull();
    expect(routeForPath(`/lesson-plans/${PLAN}`, '/(student)/home')).toBe('/(student)/home');
  });

  it('puts nothing of the push (a title, a comment) in the route', () => {
    expect(routeForPath(`/lesson-plans/${PLAN}`, TEACHER, { schoolId: SCHOOL, title: 'Fractions with Abebe', body: 'x' })).toBe(`/lesson-plans/${PLAN}?schoolId=${SCHOOL}`);
  });
});
