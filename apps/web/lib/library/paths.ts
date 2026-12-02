/**
 * Routes of the library screens. Only ids and the school's slug go into a path (never a title, a name, a link or a search text).
 */
const base = (slug: string) => `/s/${encodeURIComponent(slug)}/library`;

export const libraryPath = (slug: string): string => base(slug);

export const resourcePath = (slug: string, resourceId: string): string => `${base(slug)}/resources/${resourceId}`;

export const collectionPath = (slug: string, collectionId: string): string => `${base(slug)}/collections/${collectionId}`;
