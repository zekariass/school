/** Query keys of the digital library. Everything under this root is memory-only (what a school shares with its children). */

export const LIBRARY_ROOT = 'library';

export const capabilitiesKey = (schoolId: string) => [LIBRARY_ROOT, 'capabilities', schoolId] as const;
export const resourcesKey = (schoolId: string, q: string, type: string, categoryId: string) => [LIBRARY_ROOT, 'resources', schoolId, q, type, categoryId] as const;
export const resourceKey = (schoolId: string, resourceId: string) => [LIBRARY_ROOT, 'resource', schoolId, resourceId] as const;
export const categoriesKey = (schoolId: string) => [LIBRARY_ROOT, 'categories', schoolId] as const;
export const collectionsKey = (schoolId: string) => [LIBRARY_ROOT, 'collections', schoolId] as const;
export const collectionKey = (schoolId: string, collectionId: string) => [LIBRARY_ROOT, 'collection', schoolId, collectionId] as const;

/** Nothing of the library is written to TanStack's persisted cache: it is asked again, and access is decided again, every time. */
export function isPersistableLibraryQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== LIBRARY_ROOT;
}

export const LIBRARY_GC_MS = 3 * 60_000;
export const LIBRARY_PAGE_SIZE = 20;
export const LIBRARY_MAX_PAGES = 6;

export function nextLibraryPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= LIBRARY_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
