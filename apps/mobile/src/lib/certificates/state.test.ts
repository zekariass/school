import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { isFeatureOff, isNotFound, needsConnection, viewState } from './state';

const problem = (status: number, code: string) => new ApiRequestError(status, { type: 'about:blank', title: 't', status, code } as never);
const query = (error: unknown, over: Partial<{ isPending: boolean; fetchStatus: 'fetching' | 'paused' | 'idle' }> = {}) => ({
  isPending: false,
  isError: error !== undefined,
  error,
  fetchStatus: 'idle' as const,
  ...over,
});

describe('failures', () => {
  it('knows a school without the feature (403) or with badges off (409)', () => {
    expect(isFeatureOff(problem(403, 'certificate.feature_disabled'))).toBe(true);
    expect(isFeatureOff(problem(409, 'points.badges_disabled'))).toBe(true);
    expect(isFeatureOff(problem(403, 'points.access_denied'))).toBe(false);
  });
  it('calls only a 404 "not found"; a 403 shows the API\'s own words', () => {
    expect(isNotFound(problem(404, 'certificate.not_found'))).toBe(true);
    expect(isNotFound(problem(403, 'points.access_denied'))).toBe(false);
  });
  it('knows an answer that never came', () => {
    expect(needsConnection(new ApiRequestError(undefined))).toBe(true);
    expect(needsConnection(problem(500, 'x'))).toBe(false);
  });
});

describe('viewState', () => {
  it('loads, then is ready', () => {
    expect(viewState(query(undefined, { isPending: true, fetchStatus: 'fetching' }), false)).toBe('loading');
    expect(viewState(query(undefined), true)).toBe('ready');
  });
  it('is offline while the first read is paused or failed without an answer, and keeps what is on screen', () => {
    expect(viewState(query(undefined, { isPending: true, fetchStatus: 'paused' }), false)).toBe('offline');
    expect(viewState(query(new ApiRequestError(undefined)), false)).toBe('offline');
    expect(viewState(query(new ApiRequestError(undefined)), true)).toBe('ready');
  });
  it('lets a refusal win over what is in memory', () => {
    expect(viewState(query(problem(404, 'certificate.not_found')), true)).toBe('gone');
    expect(viewState(query(problem(403, 'certificate.feature_disabled')), true)).toBe('off');
    expect(viewState(query(problem(500, 'x')), false)).toBe('error');
  });
});
