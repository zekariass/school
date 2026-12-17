import { ApiRequestError } from '@/lib/api-error';

/**
 * What a screen of report cards shows for a failure, from the answer alone. Nothing here decides who may see what.
 */

/** No answer at all (offline, timeout): nothing is kept on the phone, so the screen says it needs a connection. */
export function needsConnection(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === undefined && error.problem === undefined;
}

/** The school has not turned report cards on (403 `reportcards.feature_disabled`). */
export function isFeatureOff(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === 'reportcards.feature_disabled';
}

/**
 * 403 or 404: the person may not (or may no longer) see this. A link that was restricted or revoked stops working on the next
 * call, so a screen that gets this drops what it showed before.
 */
export function isNothingHere(error: unknown): boolean {
  return error instanceof ApiRequestError && (error.status === 404 || error.status === 403) && !isFeatureOff(error);
}

/** 409 `reportcards.request_exists`: the student already has an open request. */
export function isRequestExists(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 409 && error.problem?.code === 'reportcards.request_exists';
}

export type ViewState = 'loading' | 'offline' | 'off' | 'gone' | 'error' | 'empty' | 'ready';

export interface QueryLike {
  isPending: boolean;
  isError: boolean;
  error: unknown;
  fetchStatus: 'fetching' | 'paused' | 'idle';
}

/**
 * One state for a screen. A refusal of the latest read wins over what is already in memory (access that ended shows nothing);
 * a lost connection keeps what the open screen already loaded.
 */
export function viewState(query: QueryLike, hasItems: boolean): ViewState {
  if (query.isError && isFeatureOff(query.error)) return 'off';
  if (query.isError && isNothingHere(query.error)) return 'gone';
  if (hasItems) return 'ready';
  if (query.isPending) return query.fetchStatus === 'paused' ? 'offline' : 'loading';
  if (query.isError) return needsConnection(query.error) ? 'offline' : 'error';
  return 'empty';
}
