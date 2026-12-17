import { describe, expect, it } from 'vitest';

import { PAYMENT_START_TIMEOUT_MS, REQUEST_TIMEOUT_MS, requestTimeoutMs } from './request-timeout';

describe('requestTimeoutMs', () => {
  it('gives starting a payment longer than an ordinary call', () => {
    expect(PAYMENT_START_TIMEOUT_MS).toBeGreaterThan(REQUEST_TIMEOUT_MS);
    expect(requestTimeoutMs('POST', 'https://api.example/api/v1/payments')).toBe(PAYMENT_START_TIMEOUT_MS);
    expect(requestTimeoutMs('post', 'http://10.0.0.2:8180/api/v1/payments/')).toBe(PAYMENT_START_TIMEOUT_MS);
  });
  it('leaves every other request as it was', () => {
    expect(requestTimeoutMs('GET', 'https://api.example/api/v1/payments/abc')).toBe(REQUEST_TIMEOUT_MS);
    expect(requestTimeoutMs('POST', 'https://api.example/api/v1/payments/abc/confirm')).toBe(REQUEST_TIMEOUT_MS);
    expect(requestTimeoutMs('POST', 'https://api.example/api/v1/sync')).toBe(REQUEST_TIMEOUT_MS);
    expect(requestTimeoutMs(undefined, 'https://api.example/api/v1/payments')).toBe(REQUEST_TIMEOUT_MS);
  });
});
