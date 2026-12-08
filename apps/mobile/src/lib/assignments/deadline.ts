/**
 * Which deadline a screen shows, and the teacher's form for an extension. Pure.
 */
import { addDays } from '@/lib/attendance/dates';
import { fromInstant, toInstant, type SchedulePick } from '@/lib/feed/schedule';

import type { Assignment, Extension, ExtensionBody, ExtensionReason, ExtensionTarget } from './types';

export interface ShownDeadline {
  dueAt?: string | undefined;
  lateUntil?: string | undefined;
  /** The child has more time than the rest (their own or their group's). */
  extended: boolean;
}

/**
 * A family is shown the deadline the API worked out for the child (`myDeadlines`), never the assignment's `dueAt`; a teacher (and
 * anybody the API sends no `myDeadlines` to) the assignment's own. `null`: a family page that has no entry for the child yet,
 * where nothing about a date is said.
 */
export function shownDeadline(
  assignment: Pick<Assignment, 'dueAt' | 'lateUntil' | 'myDeadlines'>,
  who: { teacher: boolean; studentId?: string | undefined },
): ShownDeadline | null {
  if (who.teacher || !assignment.myDeadlines) return { dueAt: assignment.dueAt, lateUntil: assignment.lateUntil, extended: false };
  const mine = assignment.myDeadlines.find((deadline) => deadline.studentId === who.studentId);
  return mine ? { dueAt: mine.dueAt, lateUntil: mine.lateUntil, extended: mine.extended === true } : null;
}

export const EXTENSION_REASONS: readonly ExtensionReason[] = ['ILLNESS', 'ABSENCE', 'SUPPORT_NEEDS', 'TECHNICAL_PROBLEM', 'OTHER'];

/** The quick choices of the sheet: so many days after the assignment's own date. */
export const QUICK_DAYS = [1, 3, 7] as const;

/** `days` after the assignment's date at the same time of day, on the school's clock; never before tomorrow. */
export function pickAfter(dueAt: string, days: number, zone: string, nowMs: number): SchedulePick {
  const due = fromInstant(dueAt, zone);
  const today = fromInstant(nowMs, zone).date;
  const base = due.date < today ? today : due.date;
  return { date: addDays(base, days), minutes: due.minutes };
}

/** The sheet's starting point: the extension there is, else one day more. */
export function initialPick(dueAt: string, existing: Extension | undefined, zone: string, nowMs: number): SchedulePick {
  return existing ? fromInstant(existing.dueAt, zone) : pickAfter(dueAt, 1, zone, nowMs);
}

export type PickProblem = 'past' | 'notLater';

/** Why the date cannot be sent (the API checks again), or null. */
export function pickProblem(pick: SchedulePick, dueAt: string, zone: string, nowMs: number): PickProblem | null {
  const at = toInstant(pick, zone).getTime();
  if (at <= nowMs) return 'past';
  return at <= new Date(dueAt).getTime() ? 'notLater' : null;
}

/** The phone sets the due date and the reason; a "late until" set on the web is kept while it is still after the new date. */
export function extensionBody(target: ExtensionTarget, pick: SchedulePick, zone: string, reason: ExtensionReason, existing: Extension | undefined): ExtensionBody {
  const dueAt = toInstant(pick, zone);
  const late = existing?.lateUntil && new Date(existing.lateUntil).getTime() > dueAt.getTime() ? existing.lateUntil : undefined;
  return { ...target, dueAt: dueAt.toISOString(), reasonCode: reason, ...(late ? { lateUntil: late } : {}) };
}

export const extensionOf = (extensions: readonly Extension[] | undefined, target: ExtensionTarget): Extension | undefined =>
  extensions?.find((extension) => ('studentId' in target ? extension.studentId === target.studentId : extension.groupId === target.groupId));
