import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { isFeatureOff, isMasteryDenied, isNothingHere, needsConnection, viewState } from './state';

const problem = (code: string) => ({ type: 'about:blank', title: 't', status: 403, code }) as ConstructorParameters<typeof ApiRequestError>[1];
const featureOff = new ApiRequestError(403, problem('curriculum.feature_disabled'));
const denied = new ApiRequestError(403, problem('curriculum.mastery_denied'));
const notFound = new ApiRequestError(404);
const offline = new ApiRequestError(undefined);
const serverError = new ApiRequestError(500);

const idle = { isPending: false, isError: false, error: null, fetchStatus: 'idle' as const };

describe('failure kinds', () => {
  it('tells the switch being off from a refusal', () => {
    expect(isFeatureOff(featureOff)).toBe(true);
    expect(isFeatureOff(denied)).toBe(false);
    expect(isNothingHere(featureOff)).toBe(false);
    expect(isNothingHere(notFound)).toBe(true);
    expect(isNothingHere(denied)).toBe(true);
    expect(isNothingHere(serverError)).toBe(false);
  });
  it('knows the one refusal to record a level', () => {
    expect(isMasteryDenied(denied)).toBe(true);
    expect(isMasteryDenied(featureOff)).toBe(false);
    expect(isMasteryDenied(notFound)).toBe(false);
  });
  it('knows a call that got no answer', () => {
    expect(needsConnection(offline)).toBe(true);
    expect(needsConnection(serverError)).toBe(false);
    expect(needsConnection(new Error('x'))).toBe(false);
  });
});

describe('viewState', () => {
  it('shows loading, then ready or empty', () => {
    expect(viewState({ ...idle, isPending: true, fetchStatus: 'fetching' }, false)).toBe('loading');
    expect(viewState(idle, true)).toBe('ready');
    expect(viewState(idle, false)).toBe('empty');
  });
  it('says offline while the first read waits for a connection', () => {
    expect(viewState({ ...idle, isPending: true, fetchStatus: 'paused' }, false)).toBe('offline');
    expect(viewState({ ...idle, isError: true, error: offline }, false)).toBe('offline');
  });
  it('lets a refusal win over what was already loaded (access that ended shows nothing)', () => {
    expect(viewState({ ...idle, isError: true, error: notFound }, true)).toBe('gone');
    expect(viewState({ ...idle, isError: true, error: featureOff }, true)).toBe('off');
  });
  it('keeps what the open screen loaded when the connection is lost', () => {
    expect(viewState({ ...idle, isError: true, error: offline }, true)).toBe('ready');
  });
  it('shows an error for anything else', () => {
    expect(viewState({ ...idle, isError: true, error: serverError }, false)).toBe('error');
  });
});
