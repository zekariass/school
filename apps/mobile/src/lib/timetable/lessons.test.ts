import { describe, expect, it } from 'vitest';

import { changedCount, dayColumns, hhmm, isChanged, periodLabel, sortLessons, statusLook, teacherNames, timeRange, zoneDiffers, LESSON_STATUSES, type Lesson } from './lessons';

function lesson(over: Partial<Lesson> & { id: string; date: string }): Lesson {
  return {
    classId: 'c1',
    className: '5A',
    endAt: '2026-12-02T06:45:00Z',
    endsAt: '09:45:00',
    entryId: 'e1',
    periodId: 'p1',
    periodLabels: {},
    periodNo: 1,
    startAt: '2026-12-02T06:00:00Z',
    startsAt: '09:00:00',
    status: 'SCHEDULED',
    subjectId: 's1',
    subjectName: 'Maths',
    teachers: [],
    timeZone: 'Africa/Nairobi',
    versionId: 'v1',
    weekday: 3,
    ...over,
  } as Lesson;
}

describe('times', () => {
  it('shows the lesson’s own wall clock without seconds', () => {
    expect(hhmm('08:00:00')).toBe('08:00');
    expect(hhmm('08:00')).toBe('08:00');
    expect(timeRange({ startsAt: '08:00:00', endsAt: '08:45:00' })).toEqual({ start: '08:00', end: '08:45' });
  });

  it('names the zone only when the lesson’s differs from the one shown', () => {
    expect(zoneDiffers('Africa/Nairobi', 'Africa/Nairobi')).toBe(false);
    expect(zoneDiffers('Europe/Berlin', 'Africa/Nairobi')).toBe(true);
    expect(zoneDiffers('Europe/Berlin', null)).toBe(false);
  });
});

describe('period labels', () => {
  it('prefers the locale, then its base language, then the first written one', () => {
    expect(periodLabel({ en: 'First', am: 'አንደኛ' }, 'am')).toBe('አንደኛ');
    expect(periodLabel({ en: 'First' }, 'en-GB')).toBe('First');
    expect(periodLabel({ fr: 'Premier' }, 'en')).toBe('Premier');
    expect(periodLabel({ en: '  ' }, 'en')).toBeNull();
    expect(periodLabel(undefined, 'en')).toBeNull();
  });
});

describe('days', () => {
  it('orders a day by start, period and class', () => {
    const sorted = sortLessons([
      lesson({ id: 'b', date: '2026-12-02', startsAt: '10:00:00', periodNo: 2 }),
      lesson({ id: 'a', date: '2026-12-02', startsAt: '09:00:00', periodNo: 1, className: '6B' }),
      lesson({ id: 'c', date: '2026-12-02', startsAt: '09:00:00', periodNo: 1, className: '5A' }),
    ]);
    expect(sorted.map((l) => l.id)).toEqual(['c', 'a', 'b']);
  });

  it('keeps empty weekdays and drops an empty weekend', () => {
    const days = dayColumns('2026-11-30', '2026-12-06', [lesson({ id: 'a', date: '2026-12-02' })]);
    expect(days.map((d) => d.date)).toEqual(['2026-11-30', '2026-12-01', '2026-12-02', '2026-12-03', '2026-12-04']);
    expect(days[2]?.lessons).toHaveLength(1);
    expect(days[0]?.lessons).toHaveLength(0);
  });

  it('shows a weekend day that holds a lesson', () => {
    const days = dayColumns('2026-11-30', '2026-12-06', [lesson({ id: 'a', date: '2026-12-05', weekday: 6 })]);
    expect(days.map((d) => d.date)).toContain('2026-12-05');
    expect(days.map((d) => d.date)).not.toContain('2026-12-06');
  });
});

describe('changes', () => {
  it('counts lessons that differ from the published timetable', () => {
    const lessons = [lesson({ id: 'a', date: '2026-12-02' }), lesson({ id: 'b', date: '2026-12-02', status: 'CANCELLED' }), lesson({ id: 'c', date: '2026-12-02', status: 'ROOM_CHANGED' })];
    expect(changedCount(lessons)).toBe(2);
    expect(isChanged(lessons[0]!)).toBe(false);
  });

  it('gives every status words and an icon (never colour alone)', () => {
    for (const status of LESSON_STATUSES) {
      const look = statusLook(status);
      expect(look.labelKey).toBe(`mobile.timetable.status.${status}`);
      expect(look.icon.ios).not.toBe('');
      expect(look.icon.android).not.toBe('');
    }
    const icons = new Set(LESSON_STATUSES.map((status) => statusLook(status).icon.android));
    expect(icons.size).toBe(LESSON_STATUSES.length);
  });

  it('names the substitute alone for a substituted lesson, else the lead first', () => {
    const teachers = [
      { teacherId: 't2', role: 'CO' as const, displayName: 'Bekele' },
      { teacherId: 't1', role: 'LEAD' as const, displayName: 'Almaz' },
    ];
    expect(teacherNames({ status: 'SCHEDULED', teachers })).toEqual(['Almaz', 'Bekele']);
    expect(teacherNames({ status: 'SUBSTITUTED', substituteName: 'Chala', teachers })).toEqual(['Chala']);
    expect(teacherNames({ status: 'CANCELLED', teachers: [{ teacherId: 't', role: 'LEAD' }] })).toEqual([]);
  });
});
