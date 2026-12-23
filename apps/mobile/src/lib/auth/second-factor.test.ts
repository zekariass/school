import { afterEach, describe, expect, it } from 'vitest';

import { dropChallenge, heldChallenge, holdChallenge, signInOutcome } from './second-factor';

const CHALLENGE = 'CHALLENGE-TOKEN-0123456789abcdefghijklmnopq';

describe('signInOutcome', () => {
  it('reads tokens', () => {
    expect(signInOutcome({ accessToken: 'a.b.c', accessTokenExpiresIn: 900, refreshToken: 'r', refreshTokenExpiresIn: 10, tokenType: 'Bearer' })).toEqual({
      kind: 'signedIn',
      tokens: { accessToken: 'a.b.c', accessTokenExpiresIn: 900, refreshToken: 'r' },
    });
  });

  it('reads a second-factor challenge, with a bounded lifetime', () => {
    expect(signInOutcome({ challengeToken: CHALLENGE, expiresIn: 300, methods: ['TOTP'] })).toEqual({
      kind: 'secondFactor',
      challengeToken: CHALLENGE,
      expiresIn: 300,
    });
    expect(signInOutcome({ challengeToken: CHALLENGE, expiresIn: 99999 })).toMatchObject({ expiresIn: 900 });
    expect(signInOutcome({ challengeToken: CHALLENGE })).toMatchObject({ expiresIn: 300 });
  });

  it('refuses anything else', () => {
    for (const bad of [null, 'x', {}, { challengeToken: 'short' }, { challengeToken: 'bad token with spaces!!!!' }, { accessToken: 'a' }]) {
      expect(signInOutcome(bad)).toBeNull();
    }
  });
});

describe('the challenge in memory', () => {
  afterEach(() => dropChallenge());

  it('is kept until it expires or is dropped', () => {
    holdChallenge(CHALLENGE, 300, 1_000);
    expect(heldChallenge(1_000 + 299_000)?.token).toBe(CHALLENGE);
    expect(heldChallenge(1_000 + 300_000)).toBeNull();
    expect(heldChallenge(1_000)).toBeNull();
    holdChallenge(CHALLENGE, 300, 1_000);
    dropChallenge();
    expect(heldChallenge(1_000)).toBeNull();
  });
});
