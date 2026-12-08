import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { isFeatureOff, isNothingHere, isRequestExists, needsConnection, viewState } from './state';

const problem = (code: string) => ({ type: 'about:blank', title: 'x', status: 403, code }) as never;
const featureOff = new ApiRequestError(403, problem('reportcards.feature_disabled'));
const forbidden = new ApiRequestError(403, problem('reportcards.student_not_found'));
const notFound = new ApiRequestError(404, problem('reportcards.student_not_found'));
const exists = new ApiRequestError(409, problem('reportcards.request_exists'));
const offline = new ApiRequestError(undefined);

describe('the failures', () => {
  it('tell a switched-off school from access that is not there', () => {
    expect(isFeatureOff(featureOff)).toBe(true);
    expect(isNothingHere(featureOff)).toBe(false);
    expect(isNothingHere(forbidden)).toBe(true);
    expect(isNothingHere(notFound)).toBe(true);
    expect(isFeatureOff(forbidden)).toBe(false);
  });
  it('know an open request and a missing connection', () => {
    expect(isRequestExists(exists)).toBe(true);
    expect(isRequestExists(notFound)).toBe(false);
    expect(needsConnection(offline)).toBe(true);
    expect(needsConnection(notFound)).toBe(false);
    expect(needsConnection(new Error('x'))).toBe(false);
  });
});

describe('viewState', () => {
  const base = { isPending: false, isError: false, error: null, fetchStatus: 'idle' as const };
  it('says loading, then empty or ready', () => {
    expect(viewState({ ...base, isPending: true, fetchStatus: 'fetching' }, false)).toBe('loading');
    expect(viewState(base, false)).toBe('empty');
    expect(viewState(base, true)).toBe('ready');
  });
  it('says offline for a paused read and for a read without an answer, but keeps what is already shown', () => {
    expect(viewState({ ...base, isPending: true, fetchStatus: 'paused' }, false)).toBe('offline');
    expect(viewState({ ...base, isError: true, error: offline }, false)).toBe('offline');
    expect(viewState({ ...base, isError: true, error: offline }, true)).toBe('ready');
  });
  it('lets a refusal win over what is in memory: access that ended shows nothing', () => {
    expect(viewState({ ...base, isError: true, error: forbidden }, true)).toBe('gone');
    expect(viewState({ ...base, isError: true, error: notFound }, true)).toBe('gone');
    expect(viewState({ ...base, isError: true, error: featureOff }, true)).toBe('off');
  });
  it('says error for any other failure with nothing to show', () => {
    expect(viewState({ ...base, isError: true, error: new ApiRequestError(500) }, false)).toBe('error');
  });
});
