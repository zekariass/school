import { beforeEach, describe, expect, it, vi } from 'vitest';

import { destinationFromParams, resendCode, verifyCode } from './otp-destination';

const post = vi.hoisted(() => vi.fn());
vi.mock('@/lib/http', () => ({ authApi: { POST: post } }));
vi.mock('@/lib/api', () => ({ api: {} }));
vi.mock('@/lib/db/device-id', () => ({ getDeviceId: async () => 'device-1' }));

const ok = (data: unknown) => ({ data, response: new Response(null, { status: 200 }) });
const tokens = { accessToken: 'a.b.c', accessTokenExpiresIn: 900, refreshToken: 'r', refreshTokenExpiresIn: 10, tokenType: 'Bearer' };

describe('email sign-in requests', () => {
  beforeEach(() => post.mockReset());

  it('asks for a code by email only', async () => {
    post.mockResolvedValue(ok({ codeLength: 6, expiresIn: 300 }));
    await expect(resendCode({ email: 'parent@example.org' })).resolves.toEqual({ codeLength: 6, expiresIn: 300 });
    expect(post).toHaveBeenCalledWith('/api/v1/auth/otp/request', { body: { email: 'parent@example.org' } });
  });

  it('asks for a code by phone only', async () => {
    post.mockResolvedValue(ok({ codeLength: 6, expiresIn: 300 }));
    await resendCode({ phone: '+251911234567' });
    expect(post).toHaveBeenCalledWith('/api/v1/auth/otp/request', { body: { phone: '+251911234567' } });
  });

  it('verifies the code with the email', async () => {
    post.mockResolvedValue(ok(tokens));
    await expect(verifyCode({ email: 'parent@example.org' }, '123456')).resolves.toMatchObject({ kind: 'signedIn' });
    expect(post).toHaveBeenCalledWith('/api/v1/auth/otp/verify', {
      body: { email: 'parent@example.org', code: '123456' },
      headers: { 'X-School-Device': 'device-1' },
    });
  });

  it('keeps the second factor for an email sign-in', async () => {
    const challengeToken = 'CHALLENGE-TOKEN-0123456789abcdefghijklmnopq';
    post.mockResolvedValue(ok({ challengeToken, expiresIn: 300 }));
    await expect(verifyCode({ email: 'parent@example.org' }, '123456')).resolves.toEqual({
      kind: 'secondFactor',
      challengeToken,
      expiresIn: 300,
    });
  });

  it('reads the destination from the screen params', () => {
    expect(destinationFromParams({ email: 'parent@example.org' })).toEqual({ email: 'parent@example.org' });
    expect(destinationFromParams({ phone: '+251911234567' })).toEqual({ phone: '+251911234567' });
    expect(destinationFromParams({})).toEqual({ phone: '' });
  });
});
