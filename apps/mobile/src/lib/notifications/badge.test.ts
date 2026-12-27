import { describe, expect, it } from 'vitest';

import { badgeCountFor, MAX_BADGE } from './badge';

describe('badgeCountFor', () => {
  it('is the unread count while signed in', () => {
    expect(badgeCountFor({ signedIn: true, unread: 0 })).toBe(0);
    expect(badgeCountFor({ signedIn: true, unread: 7 })).toBe(7);
  });
  it('clears the icon when nobody is signed in', () => {
    expect(badgeCountFor({ signedIn: false, unread: 7 })).toBe(0);
    expect(badgeCountFor({ signedIn: false, unread: undefined })).toBe(0);
  });
  it('leaves the icon alone until the count is known', () => {
    expect(badgeCountFor({ signedIn: true, unread: undefined })).toBeNull();
    expect(badgeCountFor({ signedIn: true, unread: Number.NaN })).toBeNull();
  });
  it('keeps the number sane', () => {
    expect(badgeCountFor({ signedIn: true, unread: 1000 })).toBe(MAX_BADGE);
    expect(badgeCountFor({ signedIn: true, unread: -3 })).toBe(0);
    expect(badgeCountFor({ signedIn: true, unread: 2.9 })).toBe(2);
  });
});
