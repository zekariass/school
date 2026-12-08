import { ApiRequestError } from '@/lib/api-error';

import type { Assignment, RosterEntry, StudentEntry, Submission, SubmissionStatus, SubmissionType } from './types';

/**
 * What a screen shows, decided from the payload alone. The API already decided who sees what and what a person may do
 * (`capabilities`, `acceptingSubmissions`, `canStartAttempt`): the app only words it and never works out a policy.
 */

/** The API's limits (checked again there). */
export const LIMITS = { text: 20_000, feedback: 8_000, files: 10 } as const;

// --- failures --------------------------------------------------------------------------------------------------------------

/** No answer at all (offline, timeout): nothing is kept on the phone, so the screen says it needs a connection. */
export function needsConnection(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === undefined && error.problem === undefined;
}

/** The school has not turned assignments on (403 `assignments.feature_disabled`). */
export function isFeatureOff(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === 'assignments.feature_disabled';
}

/** 404 or 403: "nothing here" (a school that does not have it, an assignment the person may not see). */
export function isNothingHere(error: unknown): boolean {
  return error instanceof ApiRequestError && (error.status === 404 || error.status === 403);
}

export type ListState = 'loading' | 'offline' | 'off' | 'error' | 'empty' | 'ready';

/** One state for a list screen (nothing is persisted: a phone opened offline has nothing to show). */
export function listState(query: { isPending: boolean; isError: boolean; error: unknown; fetchStatus: 'fetching' | 'paused' | 'idle'; hasItems: boolean }): ListState {
  if (query.hasItems) return 'ready';
  if (query.isPending) return query.fetchStatus === 'paused' ? 'offline' : 'loading';
  if (query.isError) return isFeatureOff(query.error) ? 'off' : needsConnection(query.error) ? 'offline' : 'error';
  return 'empty';
}

// --- what the assignment takes -----------------------------------------------------------------------------------------------

export const acceptsText = (types: readonly SubmissionType[]): boolean => types.includes('TEXT');
export const acceptsPhotos = (types: readonly SubmissionType[]): boolean => types.includes('PHOTO');
export const acceptsPdf = (types: readonly SubmissionType[]): boolean => types.includes('FILE');

/**
 * Whether the phone can hand in this assignment at all: words or photos. An assignment that asks only for a PDF is handed in on
 * the web (the phone offers no document picker), and the screen says so.
 */
export const phoneCanHandIn = (types: readonly SubmissionType[]): boolean => acceptsText(types) || acceptsPhotos(types);

// --- a student's list --------------------------------------------------------------------------------------------------------

/** The columns of "My work": what to do, what waits for the teacher, what is settled. */
export type WorkGroup = 'todo' | 'waiting' | 'done';

export const WORK_GROUPS: readonly WorkGroup[] = ['todo', 'waiting', 'done'];

/** Where an assignment sits in a student's list. A draft or a requested change is still "to do". Sorting only. */
export function workGroup(entry: Pick<StudentEntry, 'latest'>): WorkGroup {
  switch (entry.latest?.status) {
    case 'SUBMITTED':
      return 'waiting';
    case 'RETURNED':
    case 'EXCUSED':
    case 'MISSING':
      return 'done';
    default:
      return 'todo';
  }
}

export const inGroup = (entries: readonly StudentEntry[], group: WorkGroup): StudentEntry[] => entries.filter((entry) => workGroup(entry) === group);

export type DueState = 'none' | 'overdue' | 'soon' | 'later';

const DAY_MS = 86_400_000;

/** How near the deadline is, for the badge only (late work is the API's decision: `acceptingSubmissions`). */
export function dueState(dueAt: string | undefined | null, now: Date): DueState {
  if (!dueAt) return 'none';
  const due = new Date(dueAt).getTime();
  if (Number.isNaN(due)) return 'none';
  if (due < now.getTime()) return 'overdue';
  return due - now.getTime() <= DAY_MS ? 'soon' : 'later';
}

/** The pages of a list of student entries, each assignment once (a page boundary can repeat one), first copy wins. */
export function flattenEntries(pages: readonly { items: StudentEntry[] }[] | undefined): StudentEntry[] {
  const seen = new Set<string>();
  const out: StudentEntry[] = [];
  for (const page of pages ?? []) {
    for (const entry of page.items) {
      if (seen.has(entry.assignment.id)) continue;
      seen.add(entry.assignment.id);
      out.push(entry);
    }
  }
  return out;
}

/** The pages of a list of assignments, each once. */
export function flattenAssignments(pages: readonly { items: Assignment[] }[] | undefined): Assignment[] {
  const seen = new Set<string>();
  const out: Assignment[] = [];
  for (const page of pages ?? []) {
    for (const item of page.items) {
      if (seen.has(item.id)) continue;
      seen.add(item.id);
      out.push(item);
    }
  }
  return out;
}

// --- one assignment, one student ------------------------------------------------------------------------------------------------

export const latestAttempt = (attempts: readonly Submission[]): Submission | undefined => (attempts.length > 0 ? attempts[attempts.length - 1] : undefined);

/** An open draft the person may edit: the attempt itself says so. */
export function editableDraft(attempts: readonly Submission[]): Submission | undefined {
  const last = latestAttempt(attempts);
  return last && last.status === 'DRAFT' && last.capabilities.canEdit ? last : undefined;
}

/** The newest attempt that carries teacher feedback. */
export function latestFeedback(attempts: readonly Submission[]): Submission | undefined {
  for (let index = attempts.length - 1; index >= 0; index--) if (attempts[index]!.feedback) return attempts[index];
  return undefined;
}

/**
 * What the hand-in form offers. `continue`: a draft that the API says may be edited (made on the web) is finished and handed in.
 * `start`: a first attempt, or the one after the teacher asked for a resubmission. `null`: nothing to hand in. The API's
 * `canSubmit` and `acceptingSubmissions` decide first; `canStartAttempt` (only in a student's list entry) is used when known.
 * The API still answers 409 for the rest (attempts used up, marked by the teacher) and the screen shows its sentence.
 */
export function handInMode(
  assignment: Pick<Assignment, 'capabilities' | 'acceptingSubmissions' | 'submissionTypes'>,
  attempts: readonly Submission[],
  canStartAttempt?: boolean,
): 'start' | 'continue' | null {
  if (!phoneCanHandIn(assignment.submissionTypes)) return null;
  if (!assignment.capabilities.canSubmit || assignment.acceptingSubmissions === false) return null;
  if (editableDraft(attempts)) return 'continue';
  const last = latestAttempt(attempts);
  if (last && last.status !== 'RESUBMIT_REQUESTED') return null;
  if (last === undefined && canStartAttempt === false) return null;
  return 'start';
}

// --- who is looking ----------------------------------------------------------------------------------------------------------------

export interface MembershipLike {
  type: string;
  schoolId: string;
  studentId?: string | undefined;
}

export interface StudentRef {
  schoolId: string;
  schoolName: string;
  studentId: string;
}

/** The student's own (school, student id) pairs from `/me` memberships, each school once (a transfer may leave two). */
export function studentRefs(memberships: readonly (MembershipLike & { schoolName?: string | undefined })[] | undefined): StudentRef[] {
  const seen = new Set<string>();
  const out: StudentRef[] = [];
  for (const membership of memberships ?? []) {
    if (membership.type !== 'STUDENT' || !membership.studentId || seen.has(membership.schoolId)) continue;
    seen.add(membership.schoolId);
    out.push({ schoolId: membership.schoolId, schoolName: membership.schoolName ?? '', studentId: membership.studentId });
  }
  return out;
}

export interface ChildLike {
  studentId: string;
  givenName: string;
  displayName: string;
  schools: readonly { schoolId: string }[];
  permissions: { canViewAcademics: boolean };
}

export type Viewer =
  | { kind: 'teacher' }
  | { kind: 'student'; studentId: string }
  | { kind: 'guardian'; children: readonly { studentId: string; name: string }[] }
  | { kind: 'reader' };

/**
 * Whose page this is, only to choose which student's attempts to ask for (the API authorizes every read): a reviewing teacher
 * (the assignment's own `canReview`), the student of the school, a guardian's children of that school whose link allows
 * academics, or somebody who may only read the assignment.
 */
export function viewerOf(
  assignment: Pick<Assignment, 'schoolId' | 'capabilities'>,
  memberships: readonly MembershipLike[] | undefined,
  children: readonly ChildLike[] | undefined,
): Viewer {
  if (assignment.capabilities.canReview) return { kind: 'teacher' };
  const student = (memberships ?? []).find((membership) => membership.type === 'STUDENT' && membership.schoolId === assignment.schoolId && membership.studentId);
  if (student?.studentId) return { kind: 'student', studentId: student.studentId };
  const mine = (children ?? []).filter((child) => child.permissions.canViewAcademics && child.schools.some((school) => school.schoolId === assignment.schoolId));
  if (mine.length > 0) return { kind: 'guardian', children: mine.map((child) => ({ studentId: child.studentId, name: child.givenName || child.displayName })) };
  return { kind: 'reader' };
}

// --- a teacher's roster ------------------------------------------------------------------------------------------------------------

export type RosterState = 'NOT_STARTED' | SubmissionStatus;

export const rosterState = (entry: Pick<RosterEntry, 'state'>): RosterState => entry.state as RosterState;

export interface RosterSummary {
  total: number;
  handedIn: number;
  toReview: number;
  returned: number;
  notStarted: number;
  excusedOrMissing: number;
  resubmit: number;
}

/** The numbers over the top of a roster. */
export function summarizeRoster(entries: readonly Pick<RosterEntry, 'state'>[]): RosterSummary {
  const out: RosterSummary = { total: entries.length, handedIn: 0, toReview: 0, returned: 0, notStarted: 0, excusedOrMissing: 0, resubmit: 0 };
  for (const entry of entries) {
    switch (rosterState(entry)) {
      case 'SUBMITTED':
        out.toReview++;
        out.handedIn++;
        break;
      case 'RETURNED':
        out.returned++;
        out.handedIn++;
        break;
      case 'RESUBMIT_REQUESTED':
        out.resubmit++;
        out.handedIn++;
        break;
      case 'EXCUSED':
      case 'MISSING':
        out.excusedOrMissing++;
        break;
      case 'NOT_STARTED':
        out.notStarted++;
        break;
      default:
        break;
    }
  }
  return out;
}

/** Every roster entry of the loaded pages, a student once, in the order first seen. */
export function mergeRoster(pages: readonly { items: RosterEntry[] }[] | undefined): RosterEntry[] {
  const seen = new Set<string>();
  const out: RosterEntry[] = [];
  for (const page of pages ?? []) {
    for (const entry of page.items) {
      if (seen.has(entry.studentId)) continue;
      seen.add(entry.studentId);
      out.push(entry);
    }
  }
  return out;
}

/** What a teacher can do with a roster row, from the attempt's own flags (never from a role). The API refuses what is not allowed. */
export function rosterActions(entry: RosterEntry, groupWork = false): { review: boolean; mark: boolean; unmark: boolean } {
  const caps = entry.latest?.capabilities;
  const state = rosterState(entry);
  const review = !!caps?.canReview && state === 'SUBMITTED';
  // A group's work is one: the API refuses to mark a single member missing or excused.
  if (groupWork) return { review, mark: false, unmark: false };
  return {
    review,
    mark: state === 'NOT_STARTED' || (!!caps?.canMark && state !== 'EXCUSED' && state !== 'MISSING'),
    unmark: state === 'EXCUSED' || state === 'MISSING',
  };
}

/** Whether the roster row has work a teacher can open (words or pictures). */
export const hasWork = (entry: RosterEntry): boolean => !!entry.latest && (!!entry.latest.textContent || entry.latest.files.length > 0);
