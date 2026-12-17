import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { LIBRARY_PAGE_SIZE } from './keys';
import type { LibraryCapabilities, LibraryCategory, LibraryCollectionDetail, LibraryCollectionPage, LibraryResource, LibraryResourcePage } from './types';

/** Reading only: the phone adds and changes nothing in the library. */

const page = (cursor: string | undefined) => ({ limit: LIBRARY_PAGE_SIZE, ...(cursor ? { cursor } : {}) });

export const fetchLibraryCapabilities = (schoolId: string): Promise<LibraryCapabilities> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/library/capabilities', { params: { path: { schoolId } } })));

export const fetchResources = (schoolId: string, filter: { q: string; type: string; categoryId: string }, cursor?: string): Promise<LibraryResourcePage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/library/resources', {
        params: {
          path: { schoolId },
          query: {
            ...page(cursor),
            ...(filter.q ? { q: filter.q } : {}),
            ...(filter.type ? { resourceType: filter.type } : {}),
            ...(filter.categoryId ? { categoryId: filter.categoryId } : {}),
          },
        },
      }),
    ),
  );

export const fetchResource = (schoolId: string, resourceId: string): Promise<LibraryResource> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/library/resources/{resourceId}', { params: { path: { schoolId, resourceId } } })));

export const fetchCategories = (schoolId: string): Promise<LibraryCategory[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/library/categories', { params: { path: { schoolId } } })));

export const fetchLibraryCollections = (schoolId: string, cursor?: string): Promise<LibraryCollectionPage> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/library/collections', { params: { path: { schoolId }, query: page(cursor) } })));

export const fetchLibraryCollection = (schoolId: string, collectionId: string): Promise<LibraryCollectionDetail> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/library/collections/{collectionId}', { params: { path: { schoolId, collectionId } } })));

/** A one-time link to the file itself (the API signs it only where downloading is allowed). Never cached, never kept. */
export const fetchOriginalLink = (mediaId: string): Promise<string> =>
  request(async () => unwrap(await api.GET('/api/v1/media/{id}/url', { params: { path: { id: mediaId }, query: { variant: 'ORIGINAL' } } })).url);
