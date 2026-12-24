import { describe, expect, it } from 'vitest';

import { awardDate } from './date-line';

// 2026-12-22 21:30 UTC is already 23 December in Addis Ababa (UTC+3) and still 22 December in UTC.
const AWARDED = '2026-12-22T21:30:00Z';

describe('awardDate', () => {
  it('uses the school\'s time zone, never the phone\'s', () => {
    const addis = awardDate({ awardedAt: AWARDED, timeZone: 'Africa/Addis_Ababa', calendarCode: 'GREGORIAN', language: 'en' });
    const utc = awardDate({ awardedAt: AWARDED, timeZone: 'UTC', calendarCode: 'GREGORIAN', language: 'en' });
    expect(addis).toBe('December 23, 2026');
    expect(utc).toBe('December 22, 2026');
  });

  it('draws the Ethiopian calendar when the school\'s default calendar is Ethiopian', () => {
    // 23 December 2026 is 14 Tahsas 2019 E.C.
    expect(awardDate({ awardedAt: AWARDED, timeZone: 'Africa/Addis_Ababa', calendarCode: 'ETHIOPIAN', language: 'en' })).toBe('Tahsas 14, 2019 E.C.');
    expect(awardDate({ awardedAt: AWARDED, timeZone: 'Africa/Addis_Ababa', calendarCode: 'ETHIOPIAN', language: 'am' })).toContain('2019');
  });

  it('decides the Ethiopian day in the school\'s zone too', () => {
    expect(awardDate({ awardedAt: AWARDED, timeZone: 'UTC', calendarCode: 'ETHIOPIAN', language: 'en' })).toBe('Tahsas 13, 2019 E.C.');
  });

  it('falls back to Gregorian for a calendar the phone cannot draw, and to UTC for an unknown zone', () => {
    expect(awardDate({ awardedAt: AWARDED, timeZone: 'UTC', calendarCode: 'HIJRI', language: 'en' })).toBe('December 22, 2026');
    expect(awardDate({ awardedAt: AWARDED, timeZone: 'Nowhere/Land', calendarCode: 'GREGORIAN', language: 'en' })).toBe('December 22, 2026');
  });

  it('survives a language tag the runtime does not know and an instant that is not a date', () => {
    expect(awardDate({ awardedAt: AWARDED, timeZone: 'UTC', calendarCode: 'GREGORIAN', language: 'not a tag' })).toBe('December 22, 2026');
    expect(awardDate({ awardedAt: 'yesterday', timeZone: 'UTC', calendarCode: 'GREGORIAN', language: 'en' })).toBe('');
  });
});
