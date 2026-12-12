import { TUTORING_GC_MS, TUTORING_ROOT } from '@/lib/tutoring/keys';

import type { EnrolmentScope, GroupSearchParams } from './types';

/**
 * Query keys of the group classes (M47 phone). A class search, an enrolment (a child's first name, a tutor, a price, a session's
 * time) and a tutor's roster (first names, age bands and grades) are children's data: every key lives under the memory-only
 * `tutoring` root (`isPersistableTutoringQuery`), so none is ever written to the phone, and `clearTutoringMemory` removes them at
 * sign-out. Keys hold ids, a scope and the search's own parameters (ids and numbers; the words typed are in the key of the search only
 * while it is in memory). A join ticket is never a query: it is a credential and lives in one component's state.
 */
export const GROUPS_SEGMENT = 'groups';

export const gk = {
  root: [TUTORING_ROOT, GROUPS_SEGMENT] as const,
  search: (params: GroupSearchParams) => [TUTORING_ROOT, GROUPS_SEGMENT, 'search', params] as const,
  classOne: (classId: string) => [TUTORING_ROOT, GROUPS_SEGMENT, 'class', classId] as const,
  enrolments: (scope: EnrolmentScope) => [TUTORING_ROOT, GROUPS_SEGMENT, 'enrolments', scope] as const,
  enrolmentsRoot: [TUTORING_ROOT, GROUPS_SEGMENT, 'enrolments'] as const,
  enrolment: (enrolmentId: string) => [TUTORING_ROOT, GROUPS_SEGMENT, 'enrolment', enrolmentId] as const,
  /** The receipt of a paid enrolment (a paid amount, a tutor's name): read once, in memory only. */
  receipt: (enrolmentId: string) => [TUTORING_ROOT, GROUPS_SEGMENT, 'receipt', enrolmentId] as const,
  /** M47d: the family's requests and places in HOME classes (a child's first name, a tutor, the area; never the venue). */
  places: (scope: EnrolmentScope) => [TUTORING_ROOT, GROUPS_SEGMENT, 'places', scope] as const,
  placesRoot: [TUTORING_ROOT, GROUPS_SEGMENT, 'places'] as const,
  place: (placeId: string) => [TUTORING_ROOT, GROUPS_SEGMENT, 'place', placeId] as const,
  /** Whether the family has any enrolment at all: one row of each scope, asked once. */
  probe: [TUTORING_ROOT, GROUPS_SEGMENT, 'probe'] as const,
  /** The tutor's own classes and one weekly time. */
  mine: [TUTORING_ROOT, GROUPS_SEGMENT, 'mine'] as const,
  mySection: (sectionId: string) => [TUTORING_ROOT, GROUPS_SEGMENT, 'section', sectionId] as const,
};

/** A family's or a tutor's group data stays in memory for three minutes after the screen is left. */
export const GROUPS_GC_MS = TUTORING_GC_MS;
/** A search or a class answer is shown again without asking for two minutes (going back from the class costs no search). */
export const GROUPS_STALE_MS = 2 * 60_000;
/** The API pages at 20; a phone reads at most ten pages of a list. */
export const GROUPS_PAGE = 20;
export const GROUPS_MAX_PAGES = 10;
/** How often a held enrolment (or a session about to open) is read again. */
export const GROUP_POLL_MS = 30_000;
/** How often a held enrolment whose countdown reached zero is read again, until the API says what became of it. */
export const GROUP_CHECK_MS = 5_000;

export function nextGroupPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= GROUPS_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
