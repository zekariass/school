import { describe, expect, it } from 'vitest';

import { routeForPath } from '@/lib/notifications/routes';

import { dateFromPath, isTimetablePath, timetableRoute } from './notifications';

const SCHOOL = '3a9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed';
const CLASS = '6d1d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed';

describe('the timetable notification paths', () => {
  it('reads only a plain date from the query', () => {
    expect(dateFromPath('/timetable?date=2026-12-03')).toBe('2026-12-03');
    expect(dateFromPath(`/timetable/classes/${CLASS}?date=2026-12-03&x=1`)).toBe('2026-12-03');
    expect(dateFromPath('/timetable?date=2026-02-31')).toBeNull();
    expect(dateFromPath('/timetable?date=tomorrow')).toBeNull();
    expect(dateFromPath('/timetable?date=../../x')).toBeNull();
    expect(dateFromPath('/timetable')).toBeNull();
  });

  it('knows its paths', () => {
    expect(isTimetablePath('/timetable')).toBe(true);
    expect(isTimetablePath(`/timetable/classes/${CLASS}`)).toBe(true);
    expect(isTimetablePath('/timetable/classes/nope')).toBe(false);
    expect(isTimetablePath('/timetables')).toBe(false);
  });

  it('opens my lessons with the date and the school, and nothing else', () => {
    expect(timetableRoute('/timetable', '/timetable', '/(teacher)/classes', null)).toBe('/timetable');
    expect(timetableRoute('/timetable?date=2026-12-03', '/timetable', '/(teacher)/classes', SCHOOL)).toBe(`/timetable?date=2026-12-03&schoolId=${SCHOOL}`);
  });

  it('opens a class week with the date and the school', () => {
    expect(timetableRoute(`/timetable/classes/${CLASS}?date=2026-12-03`, `/timetable/classes/${CLASS}`, '/(guardian)/home', SCHOOL)).toBe(
      `/timetable/classes/${CLASS}?date=2026-12-03&schoolId=${SCHOOL}`,
    );
  });

  it('opens nothing without a role, and nothing for another path', () => {
    expect(timetableRoute('/timetable', '/timetable', null, null)).toBeNull();
    expect(timetableRoute('/timetable/other', '/timetable/other', '/(guardian)/home', null)).toBeNull();
  });
});

describe('routeForPath and the timetable', () => {
  it('maps the three paths the API sends', () => {
    const teacher = '/(teacher)/classes';
    expect(routeForPath('/timetable', teacher, { schoolId: SCHOOL })).toBe(`/timetable?schoolId=${SCHOOL}`);
    expect(routeForPath('/timetable?date=2026-12-03', teacher, { schoolId: SCHOOL })).toBe(`/timetable?date=2026-12-03&schoolId=${SCHOOL}`);
    expect(routeForPath(`/timetable/classes/${CLASS}?date=2026-12-03`, '/(guardian)/home', { body: { schoolId: SCHOOL } })).toBe(
      `/timetable/classes/${CLASS}?date=2026-12-03&schoolId=${SCHOOL}`,
    );
  });

  it('never follows a bad id, a bad school or a bad date', () => {
    expect(routeForPath('/timetable/classes/not-an-id?date=2026-12-03', '/(guardian)/home')).toBeNull();
    expect(routeForPath('/timetable?date=bad', '/(teacher)/classes', { schoolId: '../x' })).toBe('/timetable');
    expect(routeForPath(`/timetable/classes/${CLASS}/extra`, '/(guardian)/home')).toBeNull();
    expect(routeForPath('/timetable', null)).toBeNull();
  });
});
