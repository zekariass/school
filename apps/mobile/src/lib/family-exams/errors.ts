import { ApiRequestError } from '@/lib/api-error';

/** No answer at all (offline, timeout). */
export const isOfflineError = (error: unknown): boolean => error instanceof ApiRequestError && error.status === undefined && error.problem === undefined;

/** 403 (grading or exams switched off) or 404 (no link that allows it): nothing for this person here, and asking again does not help. */
export const isRefused = (error: unknown): boolean => error instanceof ApiRequestError && (error.status === 403 || error.status === 404);
