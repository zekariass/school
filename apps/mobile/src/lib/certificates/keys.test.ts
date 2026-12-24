import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { badgesKey, certificateKey, classAccessKey, isPersistableCertificateQuery, sheetKey } from './keys';

const KEYS = [certificateKey('s', 'st', 'b', null), certificateKey('s', 'st', 'b', 'am'), sheetKey('s', 'c', 'b', null), badgesKey('s'), classAccessKey('s', 'c')];

describe('isPersistableCertificateQuery', () => {
  it('keeps every certificate query out of the persisted cache: names and badges describe children', () => {
    for (const key of KEYS) expect(isPersistableCertificateQuery(key)).toBe(false);
  });
  it('does not touch other queries', () => {
    expect(isPersistableCertificateQuery(['classes', 'mine'])).toBe(true);
    expect(isPersistableCertificateQuery(['portfolio', 'item'])).toBe(true);
  });
});

describe('the single persistence predicate of the app', () => {
  it('refuses to persist any certificate query, however it is built', () => {
    for (const key of KEYS) expect(isPersistableQuery(key)).toBe(false);
    expect(isPersistableQuery(['certificates'])).toBe(false);
    expect(isPersistableQuery(['certificates', 'anything', 'x'])).toBe(false);
  });
  it('still persists what it persisted before', () => {
    expect(isPersistableQuery(['classes', 'mine'])).toBe(true);
  });
});

describe('keys', () => {
  it('name the language, so each language is its own answer', () => {
    expect(certificateKey('s', 'st', 'b', 'am')).not.toEqual(certificateKey('s', 'st', 'b', 'en'));
    expect(certificateKey('s', 'st', 'b', null)).toEqual(certificateKey('s', 'st', 'b', null));
  });
});
