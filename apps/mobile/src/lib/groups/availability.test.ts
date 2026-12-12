import { afterEach, describe, expect, it } from 'vitest';

import { GROUPS_OFF_MS, clearGroupsOff, groupsKnownOff, noteGroupsOff } from './availability';

afterEach(() => clearGroupsOff());

describe('group classes known to be off', () => {
  it('asks again only after ten minutes (a probe is not repeated on every mount while the API says off)', () => {
    expect(groupsKnownOff(1_000)).toBe(false);
    noteGroupsOff(1_000);
    expect(groupsKnownOff(1_001)).toBe(true);
    expect(groupsKnownOff(1_000 + GROUPS_OFF_MS - 1)).toBe(true);
    expect(groupsKnownOff(1_000 + GROUPS_OFF_MS)).toBe(false);
  });

  it('is forgotten at sign-out or when an answer shows group classes are on', () => {
    noteGroupsOff(1_000);
    clearGroupsOff();
    expect(groupsKnownOff(1_001)).toBe(false);
  });
});
