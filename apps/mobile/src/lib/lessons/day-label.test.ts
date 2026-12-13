import { describe, expect, it } from 'vitest';

import { dayLabelOf } from './rules';

const ZONE = 'Africa/Nairobi'; // UTC+3, no daylight saving
const NOW = Date.parse('2026-12-12T20:00:00Z'); // 23:00 local on the 12th

describe('dayLabelOf', () => {
  it('names today and tomorrow by the civil date of the viewer zone', () => {
    expect(dayLabelOf('2026-12-12T20:30:00Z', NOW, ZONE)).toBe('today'); // 23:30 local
    expect(dayLabelOf('2026-12-12T21:30:00Z', NOW, ZONE)).toBe('tomorrow'); // 00:30 local, one hour away
    expect(dayLabelOf('2026-12-13T20:59:00Z', NOW, ZONE)).toBe('tomorrow'); // 23:59 local on the 13th
    expect(dayLabelOf('2026-12-13T21:00:00Z', NOW, ZONE)).toBeNull(); // the 14th
  });

  it('follows the zone, not UTC', () => {
    // 22:00 UTC on the 12th is still the 12th in UTC but the 13th in the viewer's zone
    expect(dayLabelOf('2026-12-12T22:00:00Z', NOW, 'UTC')).toBe('today');
    expect(dayLabelOf('2026-12-12T22:00:00Z', NOW, ZONE)).toBe('tomorrow');
  });

  it('is null for an unknown instant or a lesson already started', () => {
    expect(dayLabelOf(undefined, NOW, ZONE)).toBeNull();
    expect(dayLabelOf('not a date', NOW, ZONE)).toBeNull();
    expect(dayLabelOf('2026-12-12T19:00:00Z', NOW, ZONE)).toBeNull();
  });
});
