import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { EMPTY_FILTERS, directoryGate, filterProblems, parseAmount, showsDirectoryEntry, toSearchParams } from './model';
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
    expect(toSearchParams({ ...EMPTY_FILTERS, q: '  maths ', day: '3', acceptingOnly: true }, 'area', currency)).toEqual({ q: 'maths', areaId: 'area', day: 3, acceptingOnly: true });
  });

  it('sends amounts in minor units with the currency, and none while it is unknown', () => {
    expect(toSearchParams({ ...EMPTY_FILTERS, minRate: '100', maxRate: '250.5' }, undefined, currency)).toEqual({ minRate: 10000, maxRate: 25050, currencyCode: 'XTS' });
    expect(toSearchParams({ ...EMPTY_FILTERS, minRate: '100' }, undefined, undefined)).toEqual({});
  });

  it('reads an amount only in the decimals of the currency, never guessing a comma', () => {
    expect(parseAmount('12', 0)).toBe(12);
    expect(parseAmount('12.5', 0)).toBeNull();
    expect(parseAmount('2,5', 2)).toBeNull();
  });

  it('refuses a one-letter word, a bad amount and a reversed range', () => {
    expect(filterProblems({ ...EMPTY_FILTERS, q: 'a' }, currency)).toEqual({ q: 'queryShort' });
    expect(filterProblems({ ...EMPTY_FILTERS, minRate: 'abc' }, currency)).toEqual({ rate: 'rateInvalid' });
    expect(filterProblems({ ...EMPTY_FILTERS, minRate: '20', maxRate: '10' }, currency)).toEqual({ rate: 'rateOrder' });
  });
});

describe('a 404', () => {
  it('hides the directory even over an answer in memory', () => {
    expect(directoryGate(caps(), gone)).toBe('hidden');
  });
});
