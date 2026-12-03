/**
 * The calls of the tutor directory (M26). What a family reads (names, headlines, text, places) and what it searched for
 * live in TanStack memory only, briefly (`DIRECTORY_GC_MS`): never in storage, an address, a title, a toast or a log.
 *
 * Search is a `GET` with query parameters, as the API defines it; the page's own address never carries a filter. The API
 * limits searches and profile reads per person, so nothing here refetches by itself (focus, reconnect, retry).
 */
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import type { SearchParams } from "./view";

/** How long directory data stays in memory after the screen is left (three minutes). */
export const DIRECTORY_GC_MS = 3 * 60_000;
/** How long a search or profile answer is shown again without asking (going back from a profile costs no search). */
export const DIRECTORY_STALE_MS = 2 * 60_000;
/** Areas, the curriculum and the capabilities change rarely. */
export const REFERENCE_STALE_MS = 10 * 60_000;

export const dk = {
  capabilities: ["tutorDirectory", "capabilities"] as const,
  search: (params: SearchParams) => ["tutorDirectory", "search", params] as const,
  profile: (tutorId: string) => ["tutorDirectory", "profile", tutorId] as const,
  areas: (parentId: string | undefined) => ["tutorDirectory", "areas", parentId ?? "top"] as const,
  curriculum: ["tutorDirectory", "curriculum"] as const,
};

/** Options of every read that the API counts: never repeated on its own. */
export const COUNTED_READ = {
  gcTime: DIRECTORY_GC_MS,
  staleTime: DIRECTORY_STALE_MS,
  refetchOnWindowFocus: false,
  refetchOnReconnect: false,
  retry: false,
} as const;

const api = () => getBrowserApi();

export const fetchDirectoryCapabilities = async () => unwrap(await api().GET("/api/v1/tutor-directory/capabilities"));

export async function searchTutors(params: SearchParams, cursor: string | undefined, limit: number | undefined) {
  return unwrap(await api().GET("/api/v1/tutor-directory/search", { params: { query: { ...params, cursor, limit } } }));
}

export async function fetchDirectoryTutor(tutorId: string) {
  return unwrap(await api().GET("/api/v1/tutor-directory/tutors/{tutorId}", { params: { path: { tutorId } } }));
}

export async function fetchAreas(parentId: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutor-directory/areas", { params: { query: { parentId } } }));
}

export const fetchCurriculum = async () => unwrap(await api().GET("/api/v1/tutor-directory/curriculum"));
