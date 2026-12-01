import { describe, expect, it } from 'vitest';

import {
  autoplayAllowed,
  effectiveVariant,
  initialDataSaver,
  listBatchSize,
  listWindowSize,
  offersFullQuality,
  parseDataSaver,
  prefetchAllowed,
  scaledInterval,
  serializeDataSaver,
  type ImageVariant,
} from './rules';

describe('saved choice', () => {
  it('reads only the two values it writes', () => {
    expect(parseDataSaver('1')).toBe(true);
    expect(parseDataSaver('0')).toBe(false);
    expect(parseDataSaver('true')).toBeNull();
    expect(parseDataSaver('')).toBeNull();
    expect(parseDataSaver(null)).toBeNull();
    expect(parseDataSaver(undefined)).toBeNull();
    expect(parseDataSaver(serializeDataSaver(true))).toBe(true);
    expect(parseDataSaver(serializeDataSaver(false))).toBe(false);
  });

  it('starts from the saved choice, then the system low-data mode, then off', () => {
    expect(initialDataSaver(null)).toBe(false);
    expect(initialDataSaver(null, undefined)).toBe(false);
    expect(initialDataSaver(null, true)).toBe(true);
    expect(initialDataSaver(true, false)).toBe(true);
    expect(initialDataSaver(false, true)).toBe(false);
  });
});

describe('effectiveVariant (rule table)', () => {
  const table: [ImageVariant, boolean, boolean, ImageVariant][] = [
    // requested, dataSaver, fullQuality, result
    ['THUMB', false, false, 'THUMB'],
    ['SMALL', false, false, 'SMALL'],
    ['MEDIUM', false, false, 'MEDIUM'],
    ['MEDIUM', false, true, 'MEDIUM'],
    ['THUMB', true, false, 'THUMB'],
    ['SMALL', true, false, 'THUMB'],
    ['SMALL', true, true, 'THUMB'],
    ['MEDIUM', true, false, 'SMALL'],
    ['MEDIUM', true, true, 'MEDIUM'],
  ];
  it.each(table)('%s, data saver %s, full quality %s gives %s', (requested, dataSaver, fullQuality, expected) => {
    expect(effectiveVariant(requested, { dataSaver, fullQuality })).toBe(expected);
  });

  it('treats a missing fullQuality as not loaded', () => {
    expect(effectiveVariant('MEDIUM', { dataSaver: true })).toBe('SMALL');
  });

  it('never asks for more than was requested', () => {
    const rank = { THUMB: 0, SMALL: 1, MEDIUM: 2 } as const;
    for (const [requested, dataSaver, fullQuality] of table) {
      expect(rank[effectiveVariant(requested, { dataSaver, fullQuality })]).toBeLessThanOrEqual(rank[requested]);
    }
  });
});

describe('full quality button', () => {
  it('is offered only while the data saver holds a picture back', () => {
    expect(offersFullQuality({ dataSaver: true, fullQuality: false })).toBe(true);
    expect(offersFullQuality({ dataSaver: true, fullQuality: true })).toBe(false);
    expect(offersFullQuality({ dataSaver: false, fullQuality: false })).toBe(false);
  });
});

describe('background polling', () => {
  it('doubles an interval with the data saver and leaves "no polling" alone', () => {
    expect(scaledInterval(8_000, true)).toBe(16_000);
    expect(scaledInterval(8_000, false)).toBe(8_000);
    expect(scaledInterval(false, true)).toBe(false);
    expect(scaledInterval(false, false)).toBe(false);
  });
});

describe('autoplay, prefetching and list windows', () => {
  it('turns autoplay and prefetching off, and shrinks list windows, with the data saver', () => {
    expect(autoplayAllowed(true)).toBe(false);
    expect(autoplayAllowed(false)).toBe(true);
    expect(prefetchAllowed(true)).toBe(false);
    expect(prefetchAllowed(false)).toBe(true);
    expect(listWindowSize(true)).toBeLessThan(listWindowSize(false));
    expect(listBatchSize(true)).toBeLessThan(listBatchSize(false));
    expect(listWindowSize(false, 7)).toBe(7);
    expect(listWindowSize(true, 2)).toBe(2);
    expect(listBatchSize(false, 6)).toBe(6);
    expect(listBatchSize(true, 3)).toBe(3);
  });
});
