import type { ProblemDetail } from '@school/api-client';

import { ApiRequestError } from '@/lib/api-error';
import type { UploadFailure } from '@/lib/media/upload-state';

import { classifyFailure, type SendOutcome, type SendProblem } from './outbox';

/** Sorting failures of the upload and of the hand-in into "try again later" or "stop" (pure, so vitest drives it without a device). */

const problemOf = (problem: ProblemDetail | undefined): SendProblem | undefined =>
  problem ? { code: problem.code, title: problem.title, detail: problem.detail } : undefined;

/**
 * A picture that could not be uploaded. No connection or too slow: try again later. A picture the school cannot use (the file is
 * not what it claims to be, it was quarantined, it could not be processed) is final and only ever described by the shared plain
 * sentence (`upload.<reason>`, never what a scanner found). Anything else the API answered is sorted like any other answer.
 */
export function outcomeOfUpload(reason: UploadFailure, problem?: ProblemDetail): SendOutcome {
  if (reason === 'network' || reason === 'timeout') return { kind: 'retry' };
  if (reason === 'other') return classifyFailure({ status: problem?.status, problem: problemOf(problem) });
  return { kind: 'final', problem: { code: `upload.${reason}` } };
}

/** An answer of the API (or none) to a call of the hand-in: 4xx is final, no answer, 408, 425, 429, 5xx and 401 are tried again. */
export function outcomeOfApi(error: ApiRequestError): SendOutcome {
  return classifyFailure({ status: error.status, retryAfterSeconds: error.retryAfterSeconds, problem: { ...problemOf(error.problem), status: error.status } });
}
