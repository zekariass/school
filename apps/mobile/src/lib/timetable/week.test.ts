import { describe, expect, it } from 'vitest';

import { isSameWeek, isoWeekday, mondayOf, shiftWeek, startDate, weekWindow } from './week';

describe('week windows', () => {
  it('numbers the weekdays from Monday', () => {
    expect(isoWeekday('2026-12-02')).toBe(3); // Wednesday
    expect(isoWeekday('2026-12-06')).toBe(7); // Sunday
    expect(isoWeekday('2026-12-07')).toBe(1);
    expect(isoWeekday('not a date')).toBe(1);
  });

  it('finds the Monday and the Monday-to-Sunday window', () => {
    expect(mondayOf('2026-12-02')).toBe('2026-11-30');
    expect(mondayOf('2026-11-30')).toBe('2026-11-30');
    expect(mondayOf('2026-12-06')).toBe('2026-11-30');
    expect(weekWindow('2026-12-02')).toEqual({ from: '2026-11-30', to: '2026-12-06' });
  });

  it('moves by whole weeks across a year end', () => {
    expect(shiftWeek('2026-12-02', 1)).toBe('2026-12-07');
    expect(shiftWeek('2026-12-02', -1)).toBe('2026-11-23');
    expect(shiftWeek('2026-12-30', 1)).toBe('2027-01-04');
  });

  it('compares weeks', () => {
    expect(isSameWeek('2026-12-06', '2026-11-30')).toBe(true);
    expect(isSameWeek('2026-12-07', '2026-11-30')).toBe(false);
  });

  it('opens on the date asked for, else on today in the SCHOOL zone (never the phone zone)', () => {
    const now = Date.parse('2026-12-02T23:30:00Z');
    expect(startDate('2026-12-10', 'Etc/GMT-3', now)).toBe('2026-12-10');
    expect(startDate(null, 'Etc/GMT-3', now)).toBe('2026-12-03');
    expect(startDate('2026-02-31', 'Etc/GMT+8', now)).toBe('2026-12-02');
    expect(startDate('garbage', 'UTC', now)).toBe('2026-12-02');
  });
});
