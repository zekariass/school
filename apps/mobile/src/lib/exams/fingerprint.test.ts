import { describe, expect, it } from 'vitest';

import { fingerprint } from './fingerprint';

describe('whether two answers are the same', () => {
  it('has nothing for no answer', () => {
    expect([fingerprint(undefined), fingerprint(null), fingerprint({}), fingerprint({ optionIds: [] }), fingerprint({ text: '  ​ ' })]).toEqual(['', '', '', '', '']);
  });

  it('cleans text the way the API stores it', () => {
    expect(fingerprint({ text: '  a\r\nb‮ ' })).toBe(fingerprint({ text: 'a\nb' }));
    expect(fingerprint({ text: 'a\tb\u0007' })).toBe(fingerprint({ text: 'a\tb' }));
    expect(fingerprint({ text: 'a' })).not.toBe(fingerprint({ text: 'b' }));
  });

  it('does not care about the order of ticked choices or matched pairs, but does about an ordering', () => {
    expect(fingerprint({ optionIds: ['b', 'a'] })).toBe(fingerprint({ optionIds: ['a', 'b'] }));
    expect(fingerprint({ pairs: [{ leftId: '2', rightId: 'y' }, { leftId: '1', rightId: 'x' }] })).toBe(
      fingerprint({ pairs: [{ leftId: '1', rightId: 'x' }, { leftId: '2', rightId: 'y' }] }),
    );
    expect(fingerprint({ order: ['a', 'b'] })).not.toBe(fingerprint({ order: ['b', 'a'] }));
  });

  it('tells kinds and values apart', () => {
    const all = [{ optionId: 'a' }, { optionIds: ['a'] }, { value: true }, { value: false }, { number: 0 }, { number: 1 }, { text: '1' }, { order: ['a'] }].map(fingerprint);
    expect(new Set(all).size).toBe(all.length);
    expect(fingerprint({ number: 2.5 })).toBe(fingerprint({ number: 2.50 }));
  });
});
