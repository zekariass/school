import { describe, expect, it } from 'vitest';

import { formatTimeIn, formatTimes } from './period-time';

describe('the times of a lesson', () => {
  it("are shown in the school's zone, whatever the phone's is", () => {
    // 05:00Z is 08:00 in Addis Ababa (UTC+3), 06:00 in Berlin (winter) and 00:00 in New York.
    expect(formatTimeIn('2027-01-04T05:00:00Z', 'Africa/Addis_Ababa', 'en')).toMatch(/^8:00\s?AM$/);
    expect(formatTimeIn('2027-01-04T05:00:00Z', 'Europe/Berlin', 'de')).toBe('06:00');
    expect(formatTimeIn('2027-01-04T05:00:00Z', 'America/New_York', 'en')).toMatch(/^12:00\s?AM$/);
  });

  it('give a range, and nothing for an instant that is not one', () => {
    expect(formatTimes('2027-01-04T05:00:00Z', '2027-01-04T05:45:00Z', 'Europe/Berlin', 'de')).toBe('06:00 – 06:45');
    expect(formatTimes('nonsense', '2027-01-04T05:45:00Z', 'Europe/Berlin', 'de')).toBe('');
    expect(formatTimeIn('x', 'UTC', 'en')).toBe('');
  });

  it('fall back to UTC for a zone the phone does not know instead of failing', () => {
    expect(formatTimeIn('2027-01-04T05:00:00Z', 'Not/AZone', 'en')).toBe('05:00');
  });
});
