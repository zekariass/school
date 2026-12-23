import { ApiRequestError } from '@/lib/api-error';

/** What a screen of certificates shows for a failure, from the answer alone. Nothing here decides who may print what. */

/** No answer at all (offline, timeout): nothing is kept on the phone, so the screen says it needs a connection. */
export function needsConnection(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === undefined && error.problem === undefined;
}

/** 403 `certificate.feature_disabled` or 409 `points.badges_disabled`: the school has not switched certificates on. */
export function isFeatureOff(error: unknown): boolean {
  if (!(error instanceof ApiRequestError)) return false;
  const code = error.problem?.code;
  return (error.status === 403 && code === 'certificate.feature_disabled') || (error.status === 409 && code === 'points.badges_disabled');
}

/** 404 (a badge not earned or revoked, a school or student the caller cannot see): one generic "not found", never explained. */
export function isNotFound(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 404;
}

export type ViewState = 'loading' | 'offline' | 'off' | 'gone' | 'error' | 'ready';

export interface QueryLike {
  isPending: boolean;
  isError: boolean;
  error: unknown;
  fetchStatus: 'fetching' | 'paused' | 'idle';
}

/** One state for a screen: a refusal of the latest read wins over what is in memory (access that ended shows nothing). */
export function viewState(query: QueryLike, hasData: boolean): ViewState {
  if (query.isError && isFeatureOff(query.error)) return 'off';
  if (query.isError && isNotFound(query.error)) return 'gone';
  if (hasData) return 'ready';
  if (query.isPending) return query.fetchStatus === 'paused' ? 'offline' : 'loading';
  if (query.isError) return needsConnection(query.error) ? 'offline' : 'error';
  return 'ready';
}
