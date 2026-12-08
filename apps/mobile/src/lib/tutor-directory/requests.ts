import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { TUTOR_PAGE_SIZE } from './keys';
import type { SearchParams } from './model';

/** Reads only: the directory has no way to contact anybody, and this app sends nothing to it but a search. */

export const fetchCapabilities = () => request(async () => unwrap(await api.GET('/api/v1/tutor-directory/capabilities')));

export const searchTutors = (params: SearchParams, cursor: string | undefined, max: number | undefined) =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/tutor-directory/search', {
        params: { query: { ...params, limit: Math.min(max ?? TUTOR_PAGE_SIZE, TUTOR_PAGE_SIZE), ...(cursor ? { cursor } : {}) } },
      }),
    ),
  );

export const fetchProfile = (tutorId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/tutor-directory/tutors/{tutorId}', { params: { path: { tutorId } } })));

export const fetchAreas = (parentId: string | undefined) =>
  request(async () => unwrap(await api.GET('/api/v1/tutor-directory/areas', { params: { query: parentId ? { parentId } : {} } })));

export const fetchCurriculum = () => request(async () => unwrap(await api.GET('/api/v1/tutor-directory/curriculum')));
export const fetchLanguages = () => request(async () => unwrap(await api.GET('/api/v1/reference/languages')));
export const fetchCountries = () => request(async () => unwrap(await api.GET('/api/v1/reference/countries')));
