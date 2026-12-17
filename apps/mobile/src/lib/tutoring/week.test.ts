import { describe, expect, it } from 'vitest';

import { dayParts, firstDayWithSlots, groupByDay, groupByPartOfDay, partOfDay, offsetText, previousStart, showsTutorZone, slotClock, weekDays, weekLimits, weekWindow, zoneNote } from './week';

describe('the strip', () => {
  it('has seven days from its start', () => {
    expect(weekDays('2026-12-12')).toEqual(['2026-12-12', '2026-12-13', '2026-12-14', '2026-12-15', '2026-12-16', '2026-12-17', '2026-12-18']);
  });

  it('asks the API for the viewer\'s own seven days, starting at midnight in the viewer\'s zone', () => {
    expect(weekWindow('2026-12-12', 'Africa/Nairobi')).toEqual({ from: '2026-12-11T21:00:00.000Z', to: '2026-12-18T21:00:00.000Z' });
    expect(weekWindow('2026-12-12', 'UTC')).toEqual({ from: '2026-12-12T00:00:00.000Z', to: '2026-12-19T00:00:00.000Z' });
  });

  it('is a week of 167 or 169 hours across a clock change, still whole days of the viewer', () => {
    const { from, to } = weekWindow('2026-03-25', 'Europe/London');
    expect((Date.parse(to) - Date.parse(from)) / 3_600_000).toBe(167);
  });

  it('never goes before today and never past the booking horizon', () => {
    expect(weekLimits('2026-12-10', '2026-12-10', 30)).toEqual({ canGoBack: false, canGoForward: true });
    expect(weekLimits('2026-12-17', '2026-12-10', 30).canGoBack).toBe(true);
    expect(weekLimits('2026-12-31', '2026-12-10', 30)).toEqual({ canGoBack: true, canGoForward: true });
    expect(weekLimits('2027-01-07', '2026-12-10', 30)).toEqual({ canGoBack: true, canGoForward: false });
    expect(weekLimits('2026-12-10', '2026-12-10', 14).canGoForward).toBe(true);
    expect(weekLimits('2026-12-10', '2026-12-10', 6).canGoForward).toBe(false);
    expect(previousStart('2026-12-13', '2026-12-10')).toBe('2026-12-10');
    expect(previousStart('2026-12-24', '2026-12-10')).toBe('2026-12-17');
  });

  it('writes a day by its weekday and number whatever the zone of the phone', () => {
    expect(dayParts('2026-12-12', 'en')).toEqual({ weekday: 'Sat', number: '12' });
  });

  it('numbers a day in the person\'s display calendar: 10 Dec 2026 is 1 Tahsas, and the weekday stays', () => {
    expect(dayParts('2026-12-10', 'en', 'ethiopian')).toEqual({ weekday: 'Thu', number: '1' });
    expect(dayParts('2026-12-09', 'en', 'ethiopian').number).toBe('30');
    expect(dayParts('2026-12-10', 'en', 'gregorian').number).toBe('10');
  });
});

describe('the slots', () => {
  const slot = (startsAt: string) => ({ startsAt, endsAt: startsAt });

  it('are grouped by the day they start in the viewer\'s zone, earliest first, none dropped', () => {
    const slots = [slot('2026-12-12T21:30:00Z'), slot('2026-12-12T08:00:00Z'), slot('2026-12-12T20:59:00Z')];
    const nairobi = groupByDay(slots, 'Africa/Nairobi');
    expect([...nairobi.keys()]).toEqual(['2026-12-13', '2026-12-12']);
    expect(nairobi.get('2026-12-12')!.map((s) => s.startsAt)).toEqual(['2026-12-12T08:00:00Z', '2026-12-12T20:59:00Z']);
    expect([...groupByDay(slots, 'UTC').keys()]).toEqual(['2026-12-12']);
    expect(groupByDay(undefined, 'UTC').size).toBe(0);
  });

  it('are written in the viewer\'s zone', () => {
    expect(slotClock('2026-12-12T12:30:00Z', 'Africa/Nairobi', 'en-GB')).toBe('15:30');
    expect(slotClock('2026-12-12T12:30:00Z', 'UTC', 'en-GB')).toBe('12:30');
  });

  it('find the first day of the strip that has one', () => {
    const days = groupByDay([slot('2026-12-14T08:00:00Z')], 'UTC');
    expect(firstDayWithSlots(days, weekDays('2026-12-12'))).toBe('2026-12-14');
    expect(firstDayWithSlots(days, weekDays('2026-12-20'))).toBeNull();
  });
});

describe('the zone shown', () => {
  const winter = Date.UTC(2026, 11, 12, 12);
  const summer = Date.UTC(2026, 5, 12, 12);

  it('is named with its offset at that moment', () => {
    expect(offsetText('Africa/Nairobi', winter)).toBe('GMT+3');
    expect(offsetText('UTC', winter)).toBe('GMT');
    expect(offsetText('Asia/Kolkata', winter)).toBe('GMT+5:30');
    expect(offsetText('America/St_Johns', winter)).toBe('GMT-3:30');
    expect(zoneNote('Europe/London', winter)).toBe('Europe/London (GMT)');
    expect(zoneNote('Europe/London', summer)).toBe('Europe/London (GMT+1)');
    expect(zoneNote('Africa/Addis_Ababa', winter)).toBe('Africa/Addis Ababa (GMT+3)');
  });

  it('judges a zone at the time shown, so a clock change between today and then counts', () => {
    const march = Date.UTC(2026, 2, 20, 12);
    const april = Date.UTC(2026, 3, 10, 12);
    // London moves to summer time on 29 March 2026; Nairobi does not move.
    expect(showsTutorZone('Europe/London', 'Africa/Nairobi', march)).toBe(true);
    expect(offsetText('Europe/London', march)).toBe('GMT');
    expect(offsetText('Europe/London', april)).toBe('GMT+1');
    // Lisbon follows London's clock all year: never mentioned, in either week.
    expect(showsTutorZone('Europe/London', 'Europe/Lisbon', march)).toBe(false);
    expect(showsTutorZone('Europe/London', 'Europe/Lisbon', april)).toBe(false);
  });

  it('shows the tutor\'s zone only when its clock differs from the viewer\'s', () => {
    expect(showsTutorZone('UTC', undefined, winter)).toBe(false);
    expect(showsTutorZone('Africa/Nairobi', 'Africa/Nairobi', winter)).toBe(false);
    expect(showsTutorZone('Africa/Nairobi', 'Africa/Addis_Ababa', winter)).toBe(false);
    expect(showsTutorZone('Africa/Nairobi', 'Europe/London', winter)).toBe(true);
  });
});

describe('the parts of a day', () => {
  it('splits at noon and at five in the afternoon, on the viewer\'s clock', () => {
    expect(partOfDay('2026-12-12T08:59:00Z', 'UTC')).toBe('MORNING');
    expect(partOfDay('2026-12-12T11:59:00Z', 'UTC')).toBe('MORNING');
    expect(partOfDay('2026-12-12T12:00:00Z', 'UTC')).toBe('AFTERNOON');
    expect(partOfDay('2026-12-12T16:59:00Z', 'UTC')).toBe('AFTERNOON');
    expect(partOfDay('2026-12-12T17:00:00Z', 'UTC')).toBe('EVENING');
    // 09:30 UTC is 12:30 in Nairobi: the same instant is an afternoon time there
    expect(partOfDay('2026-12-12T09:30:00Z', 'Africa/Nairobi')).toBe('AFTERNOON');
    expect(partOfDay('2026-12-12T09:30:00Z', 'UTC')).toBe('MORNING');
  });

  it('groups a day\'s times in order, leaves a part with none out and keeps the times as they were sent', () => {
    const slots = [{ startsAt: '2026-12-12T08:00:00Z' }, { startsAt: '2026-12-12T13:00:00Z' }, { startsAt: '2026-12-12T14:00:00Z' }, { startsAt: '2026-12-12T18:30:00Z' }];
    expect(groupByPartOfDay(slots, 'UTC').map((group) => [group.part, group.slots.length])).toEqual([['MORNING', 1], ['AFTERNOON', 2], ['EVENING', 1]]);
    expect(groupByPartOfDay(slots.slice(1, 3), 'UTC').map((group) => group.part)).toEqual(['AFTERNOON']);
    expect(groupByPartOfDay([], 'UTC')).toEqual([]);
    expect(groupByPartOfDay(slots, 'UTC')[1]?.slots).toEqual([slots[1], slots[2]]);
  });
});
