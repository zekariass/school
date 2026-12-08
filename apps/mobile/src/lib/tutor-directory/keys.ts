/**
 * Query keys of the tutor directory (M26). What a parent searched for and the tutors they read stay in memory only: nothing
 * under this root is written to the phone.
 */

export const TUTOR_DIRECTORY_ROOT = 'tutorDirectory';

export const capabilitiesKey = [TUTOR_DIRECTORY_ROOT, 'capabilities'] as const;
export const searchKey = (params: object) => [TUTOR_DIRECTORY_ROOT, 'search', params] as const;
export const profileKey = (tutorId: string) => [TUTOR_DIRECTORY_ROOT, 'profile', tutorId] as const;
export const areasKey = (parentId: string | undefined) => [TUTOR_DIRECTORY_ROOT, 'areas', parentId ?? 'top'] as const;
export const curriculumKey = [TUTOR_DIRECTORY_ROOT, 'curriculum'] as const;
export const languagesKey = [TUTOR_DIRECTORY_ROOT, 'languages'] as const;
export const countriesKey = [TUTOR_DIRECTORY_ROOT, 'countries'] as const;

export function isPersistableTutorDirectoryQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== TUTOR_DIRECTORY_ROOT;
}

export const DIRECTORY_GC_MS = 3 * 60_000;
/** How long a search or profile is shown again without asking (going back from a profile costs no search). */
export const DIRECTORY_STALE_MS = 2 * 60_000;
export const REFERENCE_STALE_MS = 10 * 60_000;
export const TUTOR_PAGE_SIZE = 20;
export const TUTOR_MAX_PAGES = 5;

export function nextTutorPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= TUTOR_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
