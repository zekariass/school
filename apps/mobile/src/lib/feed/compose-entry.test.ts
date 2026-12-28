import { describe, expect, it } from 'vitest';

import { classComposeKinds } from './compose-entry';

describe('classComposeKinds', () => {
  it('offers nothing without capabilities', () => {
    expect(classComposeKinds(undefined)).toEqual([]);
    expect(classComposeKinds({ canPost: false, canContribute: false })).toEqual([]);
  });

  it('offers what the API allows, a post first', () => {
    expect(classComposeKinds({ canPost: true, canContribute: false })).toEqual(['post']);
    expect(classComposeKinds({ canPost: false, canContribute: true })).toEqual(['contribution']);
    expect(classComposeKinds({ canPost: true, canContribute: true })).toEqual(['post', 'contribution']);
  });
});
