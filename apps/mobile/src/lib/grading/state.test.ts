import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { viewState, type QueryLike } from './state';

const query = (over: Partial<QueryLike> = {}): QueryLike => ({ isPending: false, isError: false, error: null, fetchStatus: 'idle', ...over });
const failure = (status: number | undefined, code?: string) => new ApiRequestError(status, code ? { code, status: status!, title: 'x', type: 'about:blank' } : undefined);

describe('view state', () => {
  it('loads, says it needs a connection, is empty or ready', () => {
    expect(viewState(query({ isPending: true, fetchStatus: 'fetching' }), false)).toBe('loading');
    expect(viewState(query({ isPending: true, fetchStatus: 'paused' }), false)).toBe('offline');
    expect(viewState(query({ isError: true, error: failure(undefined) }), false)).toBe('offline');
    expect(viewState(query(), false)).toBe('empty');
    expect(viewState(query(), true)).toBe('ready');
    expect(viewState(query({ isError: true, error: failure(500) }), false)).toBe('error');
  });

  it('keeps what an open screen loaded when the connection or the server fails', () => {
    expect(viewState(query({ isError: true, error: failure(undefined) }), true)).toBe('ready');
    expect(viewState(query({ isError: true, error: failure(503) }), true)).toBe('ready');
  });

  it('drops what it showed when access ended or the feature was switched off', () => {
    expect(viewState(query({ isError: true, error: failure(404, 'grading.student_not_found') }), true)).toBe('gone');
    expect(viewState(query({ isError: true, error: failure(403, 'grading.not_allowed') }), true)).toBe('gone');
    expect(viewState(query({ isError: true, error: failure(403, 'grading.feature_disabled') }), true)).toBe('off');
  });
});
