import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { EMPTY_FILTERS, TIME_MARKS, activeFilterCount, dayShort, directoryGate, filterProblems, lessonLengths, levelAfterSubjectChange, parseAmount, showsDirectoryEntry, toSearchParams } from './model';
import type { DirectoryCapabilities } from './types';

const caps = (over: Partial<DirectoryCapabilities> = {}): DirectoryCapabilities => ({ enabled: true, mayUse: true, ...over });
const gone = new ApiRequestError(404);
const currency = { code: 'XTS', minorUnits: 2 };

describe('who sees the directory', () => {
  it("follows the API's answer only", () => {
    expect(directoryGate(undefined)).toBe('loading');
    expect(directoryGate(caps({ enabled: false }))).toBe('hidden');
    expect(directoryGate(caps({ mayUse: false }))).toBe('not-verified');
    expect(directoryGate(caps())).toBe('open');
  });

  it('offers a way in only to somebody who may use it', () => {
    expect(showsDirectoryEntry(caps())).toBe(true);
    expect(showsDirectoryEntry(caps({ mayUse: false }))).toBe(false);
    expect(showsDirectoryEntry(caps({ enabled: false }))).toBe(false);
    expect(showsDirectoryEntry(undefined)).toBe(false);
  });
});

describe('the search', () => {
  it('sends nothing for an empty form and only what was chosen', () => {
    expect(toSearchParams(EMPTY_FILTERS, undefined, currency)).toEqual({});
    expect(toSearchParams({ ...EMPTY_FILTERS, q: '  maths ', day: '3', acceptingOnly: true }, 'area', currency)).toEqual({ q: 'maths', day: 3, acceptingOnly: true });
  });

  it('sends the area only for home lessons, and the classroom format only for online ones', () => {
    expect(toSearchParams({ ...EMPTY_FILTERS, deliveryMode: 'HOME', mediaFormat: 'VIDEO' }, 'area', currency)).toEqual({ deliveryMode: 'HOME', areaId: 'area' });
    expect(toSearchParams({ ...EMPTY_FILTERS, deliveryMode: 'ONLINE', mediaFormat: 'AUDIO' }, 'area', currency)).toEqual({ deliveryMode: 'ONLINE', mediaFormat: 'AUDIO' });
    expect(toSearchParams({ ...EMPTY_FILTERS, mediaFormat: 'AUDIO' }, undefined, currency)).toEqual({ mediaFormat: 'AUDIO' });
  });

  it('sends the kind, the length, the learner and the day with a time window', () => {
    expect(toSearchParams({ ...EMPTY_FILTERS, teachingType: 'INDIVIDUAL', duration: '45', ageGroup: 'PRIMARY', timeFrom: '15:00', timeTo: '18:30' }, undefined, currency)).toEqual({
      teachingType: 'INDIVIDUAL',
      duration: 45,
      ageGroup: 'PRIMARY',
      timeFrom: '15:00',
      timeTo: '18:30',
    });
    expect(toSearchParams({ ...EMPTY_FILTERS, timeFrom: '15:00' }, undefined, currency)).toEqual({});
  });

  it('sends prices in minor units with the currency, and none while it is unknown', () => {
    expect(toSearchParams({ ...EMPTY_FILTERS, minPrice: '100', maxPrice: '250.5' }, undefined, currency)).toEqual({ minPrice: 10000, maxPrice: 25050, currencyCode: 'XTS' });
    expect(toSearchParams({ ...EMPTY_FILTERS, minPrice: '100' }, undefined, undefined)).toEqual({});
  });

  it('reads an amount only in the decimals of the currency, never guessing a comma', () => {
    expect(parseAmount('12', 0)).toBe(12);
    expect(parseAmount('12.5', 0)).toBeNull();
    expect(parseAmount('2,5', 2)).toBeNull();
  });

  it('refuses a one-letter word, a bad price, a reversed range and half a time window', () => {
    expect(filterProblems({ ...EMPTY_FILTERS, q: 'a' }, currency)).toEqual({ q: 'queryShort' });
    expect(filterProblems({ ...EMPTY_FILTERS, minPrice: 'abc' }, currency)).toEqual({ price: 'priceInvalid' });
    expect(filterProblems({ ...EMPTY_FILTERS, minPrice: '20', maxPrice: '10' }, currency)).toEqual({ price: 'priceOrder' });
    expect(filterProblems({ ...EMPTY_FILTERS, timeFrom: '09:00' }, currency)).toEqual({ time: 'timeBoth' });
    expect(filterProblems({ ...EMPTY_FILTERS, timeFrom: '10:00', timeTo: '09:30' }, currency)).toEqual({ time: 'timeOrder' });
    expect(filterProblems({ ...EMPTY_FILTERS, timeFrom: '09:00', timeTo: '09:30' }, currency)).toEqual({});
  });

  it('counts the filters set, the search words not among them', () => {
    expect(activeFilterCount(EMPTY_FILTERS, false)).toBe(0);
    expect(activeFilterCount({ ...EMPTY_FILTERS, q: 'maths', subjectId: 's', acceptingOnly: true, deliveryMode: 'HOME' }, true)).toBe(4);
    // a price range and a time window count once; an area counts for home lessons only
    expect(activeFilterCount({ ...EMPTY_FILTERS, minPrice: '1', maxPrice: '2', timeFrom: '08:00', timeTo: '09:00' }, true)).toBe(2);
  });

  it('offers the half hours of a day', () => {
    expect(TIME_MARKS).toHaveLength(48);
    expect(TIME_MARKS[0]).toBe('00:00');
    expect(TIME_MARKS[47]).toBe('23:30');
  });
});

describe('a 404', () => {
  it('hides the directory even over an answer in memory', () => {
    expect(directoryGate(caps(), gone)).toBe('hidden');
  });
});

describe('the lesson lengths of the filter', () => {
  it('are the platform\'s own list, shortest first, and none hides the filter', () => {
    expect(lessonLengths(caps({ lessonDurations: [60, 30, 45, 30] }))).toEqual([30, 45, 60]);
    expect(lessonLengths(caps({ lessonDurations: [0, -5] }))).toEqual([]);
    expect(lessonLengths(caps())).toEqual([]);
    expect(lessonLengths(undefined)).toEqual([]);
  });

  it('writes a short day name', () => {
    expect(dayShort(1, 'en')).toBe('Mon');
  });
});

describe('choosing a subject', () => {
  it('keeps the chosen level when the subject still offers it', () => {
    const levels = [
      { id: 'a', versionId: 'v1' },
      { id: 'c', versionId: 'v2' },
    ];
    expect(levelAfterSubjectChange(levels, 'a', 'v1')).toBe('a');
    expect(levelAfterSubjectChange(levels, 'c', 'v1')).toBe('');
    expect(levelAfterSubjectChange(levels, 'c', undefined)).toBe('c');
    expect(levelAfterSubjectChange(levels, '', 'v1')).toBe('');
    expect(levelAfterSubjectChange(undefined, 'a', 'v1')).toBe('');
  });
});
