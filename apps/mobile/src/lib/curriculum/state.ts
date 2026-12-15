import { ApiRequestError } from '@/lib/api-error';

/**
 * What a screen of curriculum progress shows for a failure, from the answer alone. Nothing here decides who may see what.
 */

/** No answer at all (offline, timeout): nothing is kept on the phone, so the screen says it needs a connection. */
export function needsConnection(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === undefined && error.problem === undefined;
}

/** The school has not turned the curriculum on (403 `curriculum.feature_disabled`). */
export function isFeatureOff(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === 'curriculum.feature_disabled';
}

/**
 * 404 (or another 403): the person may not (or may no longer) read this. The API answers 404 for everybody who may not read a
 * child's progress, a child that does not exist included, so the screen says "nothing to show", never "not allowed".
 */
export function isNothingHere(error: unknown): boolean {
  return error instanceof ApiRequestError && (error.status === 404 || error.status === 403) && !isFeatureOff(error);
}

/** 403 `curriculum.mastery_denied`: the one answer for every person who may not record a level. */
export function isMasteryDenied(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === 'curriculum.mastery_denied';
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
