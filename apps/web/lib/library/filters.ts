/** What the browse screen asks the API for. It lives in component state only: a search text or a filter is never put in the address bar. */
export interface BrowseFilters {
  q: string;
  gradeLevelId: string;
  subjectId: string;
  categoryId: string;
  resourceType: string;
  languageCode: string;
  objectiveId: string;
  mine: boolean;
  status: string;
}

export const EMPTY_FILTERS: BrowseFilters = {
  q: "",
  gradeLevelId: "",
  subjectId: "",
  categoryId: "",
  resourceType: "",
  languageCode: "",
  objectiveId: "",
  mine: false,
  status: "",
};

/** The API takes a title text of 2 to 100 characters (a trigram match). */
export const SEARCH_MIN = 2;
export const SEARCH_MAX = 100;

/** The text to send, or undefined while it is too short (the API refuses 1 character with 422). */
export function searchTextOf(raw: string): string | undefined {
  const text = [...raw.trim().replace(/\s+/g, " ")].slice(0, SEARCH_MAX).join("");
  return [...text].length >= SEARCH_MIN ? text : undefined;
}

export interface BrowseQuery {
  q?: string;
  gradeLevelId?: string;
  subjectId?: string;
  categoryId?: string;
  resourceType?: string;
  languageCode?: string;
  objectiveId?: string;
  mine?: boolean;
  status?: string;
}

/** The query of the list call: only what is set. The default status (PUBLISHED) is the API's own, so it is not sent. */
export function toQuery(filters: BrowseFilters): BrowseQuery {
  const query: BrowseQuery = {};
  const q = searchTextOf(filters.q);
  if (q) query.q = q;
  if (filters.gradeLevelId) query.gradeLevelId = filters.gradeLevelId;
  if (filters.subjectId) query.subjectId = filters.subjectId;
  if (filters.categoryId) query.categoryId = filters.categoryId;
  if (filters.resourceType) query.resourceType = filters.resourceType;
  if (filters.languageCode) query.languageCode = filters.languageCode;
  if (filters.objectiveId) query.objectiveId = filters.objectiveId;
  if (filters.mine) query.mine = true;
  if (filters.status && filters.status !== "PUBLISHED") query.status = filters.status;
  return query;
}

/** How many filters (not the search text) are on, for the "Clear filters" button. */
export function activeFilterCount(filters: BrowseFilters): number {
  return [
    filters.gradeLevelId,
    filters.subjectId,
    filters.categoryId,
    filters.resourceType,
    filters.languageCode,
    filters.objectiveId,
    filters.mine ? "x" : "",
    filters.status && filters.status !== "PUBLISHED" ? filters.status : "",
  ].filter(Boolean).length;
}

/** True when nothing narrows the list (the empty state then says the library is empty, not that nothing matched). */
export function isUnfiltered(filters: BrowseFilters): boolean {
  return activeFilterCount(filters) === 0 && !searchTextOf(filters.q);
}
