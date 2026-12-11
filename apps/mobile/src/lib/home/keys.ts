import { TUTORING_ROOT } from '@/lib/tutoring/keys';

/**
 * Query keys of home tutorials (M48p). They live under the memory-only `tutoring` root: a request names a child (first name, grade),
 * a tutor and the family's own words, so none of it is written to the phone (`isPersistableTutoringQuery`) and `clearTutoringMemory`
 * removes it at sign-out. **The address is not a query at all** (see `address.ts`): no key here can hold it.
 */
export const HOME_ROOT = 'home';

export const hk = {
  root: [TUTORING_ROOT, HOME_ROOT] as const,
  family: [TUTORING_ROOT, HOME_ROOT, 'family'] as const,
  familyList: (status: string | undefined) => [TUTORING_ROOT, HOME_ROOT, 'family', 'list', status ?? 'all'] as const,
  /** A first page read only to know whether the family has any request (My lessons shows its switch from it). */
  familyProbe: [TUTORING_ROOT, HOME_ROOT, 'family', 'probe'] as const,
  familyOne: (requestId: string) => [TUTORING_ROOT, HOME_ROOT, 'family', 'one', requestId] as const,
  tutor: [TUTORING_ROOT, HOME_ROOT, 'tutor'] as const,
  tutorList: (status: string | undefined) => [TUTORING_ROOT, HOME_ROOT, 'tutor', 'list', status ?? 'all'] as const,
  tutorOne: (requestId: string) => [TUTORING_ROOT, HOME_ROOT, 'tutor', 'one', requestId] as const,
};

/** A request waiting for somebody is read again every minute (doubled with the data saver). */
export const HOME_POLL_MS = 60_000;
export const HOME_STALE_MS = 15_000;
/** A page of requests, and the most pages read on a phone. */
export const HOME_PAGE = 20;
export const HOME_MAX_PAGES = 10;

export function nextHomePage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= HOME_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
