/**
 * Catalog keys by enum value. Written out (not built with a template string) so the type checker verifies the shape and a test
 * checks that every key exists in `mobile.assignments.*` in en and am.
 */
import type { AssignmentStatus, AssignmentType, Contribution, ExtensionReason } from './types';
import type { RosterState } from './model';
import type { HandInStage } from './outbox';

export const TYPE_LABEL = {
  HOMEWORK: 'mobile.assignments.type.homework',
  CLASSWORK: 'mobile.assignments.type.classwork',
  PROJECT: 'mobile.assignments.type.project',
  REVISION: 'mobile.assignments.type.revision',
  OTHER: 'mobile.assignments.type.other',
} as const satisfies Record<AssignmentType, string>;

export const STATUS_LABEL = {
  DRAFT: 'mobile.assignments.status.draft',
  SCHEDULED: 'mobile.assignments.status.scheduled',
  PUBLISHED: 'mobile.assignments.status.published',
  CLOSED: 'mobile.assignments.status.closed',
  ARCHIVED: 'mobile.assignments.status.archived',
} as const satisfies Record<AssignmentStatus, string>;

/** The state of a student's work on an assignment ("not started" when there is no attempt). */
export const STATE_LABEL = {
  NOT_STARTED: 'mobile.assignments.state.notStarted',
  DRAFT: 'mobile.assignments.state.draft',
  SUBMITTED: 'mobile.assignments.state.submitted',
  RETURNED: 'mobile.assignments.state.returned',
  RESUBMIT_REQUESTED: 'mobile.assignments.state.resubmitRequested',
  EXCUSED: 'mobile.assignments.state.excused',
  MISSING: 'mobile.assignments.state.missing',
} as const satisfies Record<RosterState, string>;

/** One sentence for what each state means for the child. */
export const STATE_HINT = {
  NOT_STARTED: 'mobile.assignments.stateHint.notStarted',
  DRAFT: 'mobile.assignments.stateHint.draft',
  SUBMITTED: 'mobile.assignments.stateHint.submitted',
  RETURNED: 'mobile.assignments.stateHint.returned',
  RESUBMIT_REQUESTED: 'mobile.assignments.stateHint.resubmitRequested',
  EXCUSED: 'mobile.assignments.stateHint.excused',
  MISSING: 'mobile.assignments.stateHint.missing',
} as const satisfies Record<RosterState, string>;

export const GROUP_LABEL = {
  todo: 'mobile.assignments.group.todo',
  waiting: 'mobile.assignments.group.waiting',
  done: 'mobile.assignments.group.done',
} as const;

export const GROUP_EMPTY = {
  todo: 'mobile.assignments.group.todoEmpty',
  waiting: 'mobile.assignments.group.waitingEmpty',
  done: 'mobile.assignments.group.doneEmpty',
} as const;

/** Where a hand-in that is being sent is. */
export const STAGE_LABEL = {
  uploading: 'mobile.assignments.outbox.uploading',
  scanning: 'media.upload.checking',
  sending: 'mobile.assignments.outbox.sending',
} as const satisfies Record<HandInStage, string>;

/** Why a picture could not be used: the shared, plain upload sentences (the scanner's findings are never shown). */
export const UPLOAD_FAILURE_LABEL = {
  rejected: 'media.errors.rejected',
  quarantined: 'media.errors.quarantined',
  processing: 'media.errors.processing',
} as const;

export type FailureText = { kind: 'detail'; text: string } | { kind: 'key'; key: (typeof UPLOAD_FAILURE_LABEL)[keyof typeof UPLOAD_FAILURE_LABEL] | 'mobile.assignments.outbox.failed' };

/**
 * The words for a hand-in that failed for good: the API's own localized sentence when it sent one, the plain sentence of the
 * upload for a picture that could not be used (a quarantined file is only "could not be accepted", never what was found), else
 * a generic one.
 */
export function failureText(problem: { code?: string | undefined; detail?: string | undefined } | undefined): FailureText {
  const upload = problem?.code?.startsWith('upload.') ? (problem.code.slice('upload.'.length) as keyof typeof UPLOAD_FAILURE_LABEL) : undefined;
  if (upload && upload in UPLOAD_FAILURE_LABEL) return { kind: 'key', key: UPLOAD_FAILURE_LABEL[upload] };
  const detail = problem?.detail?.trim();
  if (detail) return { kind: 'detail', text: detail };
  return { kind: 'key', key: 'mobile.assignments.outbox.failed' };
}

export const REASON_LABEL = {
  ILLNESS: 'mobile.assignments.extension.reason.illness',
  ABSENCE: 'mobile.assignments.extension.reason.absence',
  SUPPORT_NEEDS: 'mobile.assignments.extension.reason.supportNeeds',
  TECHNICAL_PROBLEM: 'mobile.assignments.extension.reason.technical',
  OTHER: 'mobile.assignments.extension.reason.other',
} as const satisfies Record<ExtensionReason, string>;

export const QUICK_LABEL = {
  1: 'mobile.assignments.extension.plusDay',
  3: 'mobile.assignments.extension.plusThreeDays',
  7: 'mobile.assignments.extension.plusWeek',
} as const;

export const CONTRIBUTION_LABEL = {
  CREATE: 'mobile.assignments.team.started',
  EDIT: 'mobile.assignments.team.changed',
  SUBMIT: 'mobile.assignments.team.handedIn',
} as const satisfies Record<Contribution['action'], string>;
