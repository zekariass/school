import { describe, expect, it } from 'vitest';

import {
  formatRecoveryCode,
  normalizeTotpCode,
  parseSecondFactorCode,
  secondFactorDemand,
} from './second-factor';

describe('second-factor codes', () => {
  it('reads six digits of an app, with spaces', () => {
    expect(parseSecondFactorCode('123456')).toEqual({ kind: 'totp', code: '123456' });
    expect(parseSecondFactorCode(' 123 456 ')).toEqual({ kind: 'totp', code: '123456' });
    expect(parseSecondFactorCode('012345')).toEqual({ kind: 'totp', code: '012345' });
    expect(parseSecondFactorCode('12345')).toBeNull();
    expect(parseSecondFactorCode('1234567')).toBeNull();
    expect(normalizeTotpCode('12a3-45 6789')).toBe('123456');
  });

  it('reads a recovery code however it is typed', () => {
    expect(parseSecondFactorCode('abcde-fghjk')).toEqual({ kind: 'recovery', code: 'abcde-fghjk' });
    expect(parseSecondFactorCode('ABCDE FGHJK')).toEqual({ kind: 'recovery', code: 'abcde-fghjk' });
    expect(parseSecondFactorCode('abcdefghjk')).toEqual({ kind: 'recovery', code: 'abcde-fghjk' });
    expect(formatRecoveryCode('abcdefg')).toBe('abcde-fg');
    expect(formatRecoveryCode('abc')).toBe('abc');
  });

  it('refuses what cannot be a code', () => {
    for (const bad of ['', '   ', 'abcde-fghj', 'abcde-fghjkm', 'abcde-fghj1', 'abcde-fghjo', 'abcde_fghjk!', '12345a']) {
      expect(parseSecondFactorCode(bad)).toBeNull();
    }
  });

  it('names what a refusal asks for', () => {
    expect(secondFactorDemand({ code: 'mfa.step_up_required' })).toBe('step_up');
    expect(secondFactorDemand({ code: 'mfa.verification_required' })).toBe('verify');
    expect(secondFactorDemand({ code: 'mfa.enrolment_required' })).toBe('enrol');
    expect(secondFactorDemand({ code: 'auth.forbidden' })).toBeNull();
    expect(secondFactorDemand(null)).toBeNull();
    expect(secondFactorDemand('mfa.step_up_required')).toBeNull();
  });
});
