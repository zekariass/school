import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { BrowseQuery } from "./filters";
import type { CollectionVisibility, ResourceCreate, ResourceUpdate, AccessRuleRequest } from "./types";

/** Page size of the lists ("Load more"). */
export const LIBRARY_PAGE = 12;
const PICKER_PAGE = 20;

/**
 * The library holds the school's teaching material and, in a link's address or a title, can name a child or a class: it lives
 * in TanStack memory only and only briefly after the screen that used it is gone (three minutes), never in storage, a URL, a
 * title or a log. Signed links are never kept (the media cache holds them for four minutes at most).
 */
export const LIBRARY_GC_MS = 3 * 60_000;

const api = () => getBrowserApi();

/** Query keys. Everything under one root (`library`), in memory only. */
export const lk = {
  all: ["library"] as const,
  capabilities: (schoolId: string) => ["library", schoolId, "capabilities"] as const,
  list: (schoolId: string, query: BrowseQuery) => ["library", schoolId, "list", query] as const,
  one: (schoolId: string, resourceId: string) => ["library", schoolId, "one", resourceId] as const,
  access: (schoolId: string, resourceId: string) => ["library", schoolId, "one", resourceId, "access"] as const,
  objectives: (schoolId: string, resourceId: string) => ["library", schoolId, "one", resourceId, "objectives"] as const,
  objectiveSearch: (schoolId: string, text: string) => ["library", schoolId, "objective-search", text] as const,
  categories: (schoolId: string) => ["library", schoolId, "categories"] as const,
  collections: (schoolId: string) => ["library", schoolId, "collections"] as const,
  collection: (schoolId: string, collectionId: string) => ["library", schoolId, "collection", collectionId] as const,
  classes: (schoolId: string, mine: boolean) => ["library", schoolId, "classes", mine] as const,
  grades: (schoolId: string) => ["library", schoolId, "grades"] as const,
  subjects: (schoolId: string) => ["library", schoolId, "subjects"] as const,
};

// --- reads -------------------------------------------------------------------------------------

export const fetchLibraryCapabilities = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/library/capabilities", { params: { path: { schoolId } } }));

export const fetchResources = async (schoolId: string, query: BrowseQuery, cursor?: string, limit = LIBRARY_PAGE) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/library/resources", {
      params: { path: { schoolId }, query: { ...query, cursor, limit } },
    }),
  );

export const fetchResource = async (schoolId: string, resourceId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/library/resources/{resourceId}", { params: { path: { schoolId, resourceId } } }));

export const fetchAccess = async (schoolId: string, resourceId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/library/resources/{resourceId}/access", { params: { path: { schoolId, resourceId } } }));

export const fetchResourceObjectives = async (schoolId: string, resourceId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/library/resources/{resourceId}/objectives", { params: { path: { schoolId, resourceId } } }));

export const searchObjectives = async (schoolId: string, q: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/objectives/search", { params: { path: { schoolId }, query: { q, limit: PICKER_PAGE } } }));

export const fetchCategories = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/library/categories", { params: { path: { schoolId } } }));

export const fetchCollections = async (schoolId: string, cursor?: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/library/collections", { params: { path: { schoolId }, query: { cursor, limit: LIBRARY_PAGE } } }));

export const fetchCollection = async (schoolId: string, collectionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/library/collections/{collectionId}", { params: { path: { schoolId, collectionId } } }));

/** The classes the person may share with: their own (a teacher) or every active one (a manager). */
export const fetchClassChoices = async (schoolId: string, mine: boolean) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes", {
      params: { path: { schoolId }, query: { status: "ACTIVE", mine: mine || undefined, limit: 100 } },
    }),
  );

// --- resource writes ---------------------------------------------------------------------------

/** Creating carries an `Idempotency-Key` (the same while the same form is retried). */
export const createResource = async (schoolId: string, body: ResourceCreate, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/library/resources", {
      params: { path: { schoolId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateResource = async (schoolId: string, resourceId: string, body: ResourceUpdate) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/library/resources/{resourceId}", { params: { path: { schoolId, resourceId } }, body }));

export const deleteResource = async (schoolId: string, resourceId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/library/resources/{resourceId}", { params: { path: { schoolId, resourceId } } }));

export const publishResource = async (schoolId: string, resourceId: string, rightsConfirmed?: boolean) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/library/resources/{resourceId}/publish", {
      params: { path: { schoolId, resourceId } },
      body: rightsConfirmed ? { rightsConfirmed: true } : {},
    }),
  );

export type StatusMove = "unpublish" | "archive" | "reinstate";

export const moveResource = async (schoolId: string, resourceId: string, move: StatusMove) => {
  const path = { params: { path: { schoolId, resourceId } } };
  const result =
    move === "unpublish"
      ? await api().POST("/api/v1/schools/{schoolId}/library/resources/{resourceId}/unpublish", path)
      : move === "archive"
        ? await api().POST("/api/v1/schools/{schoolId}/library/resources/{resourceId}/archive", path)
        : await api().POST("/api/v1/schools/{schoolId}/library/resources/{resourceId}/reinstate", path);
  return unwrap(result);
};

export const takeDownResource = async (schoolId: string, resourceId: string, reason: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/library/resources/{resourceId}/takedown", {
      params: { path: { schoolId, resourceId } },
      body: { reason },
    }),
  );

export const replaceAccess = async (schoolId: string, resourceId: string, rules: AccessRuleRequest[]) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/library/resources/{resourceId}/access", {
      params: { path: { schoolId, resourceId } },
      body: { rules },
    }),
  );

export const replaceObjectives = async (schoolId: string, resourceId: string, objectiveIds: string[]) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/library/resources/{resourceId}/objectives", {
      params: { path: { schoolId, resourceId } },
      body: { objectiveIds },
    }),
  );

// --- collections -------------------------------------------------------------------------------

export interface CollectionBody {
  title?: string;
  description?: string;
  visibility?: CollectionVisibility;
}

/** Creating carries an `Idempotency-Key` (the same while the same form is retried). */
export const createCollection = async (schoolId: string, body: CollectionBody, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/library/collections", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const updateCollection = async (schoolId: string, collectionId: string, body: CollectionBody) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/library/collections/{collectionId}", { params: { path: { schoolId, collectionId } }, body }));

export const deleteCollection = async (schoolId: string, collectionId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/library/collections/{collectionId}", { params: { path: { schoolId, collectionId } } }));

export const replaceCollectionItems = async (schoolId: string, collectionId: string, resourceIds: string[]) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/library/collections/{collectionId}/items", {
      params: { path: { schoolId, collectionId } },
      body: { resourceIds },
    }),
  );

// --- categories (library managers) -------------------------------------------------------------

export const createCategory = async (schoolId: string, name: Record<string, string>, parentId?: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/library/categories", { params: { path: { schoolId } }, body: { name, parentId } }));

export const renameCategory = async (schoolId: string, categoryId: string, name: Record<string, string>) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/library/categories/{categoryId}", { params: { path: { schoolId, categoryId } }, body: { name } }));

export const deleteCategory = async (schoolId: string, categoryId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/library/categories/{categoryId}", { params: { path: { schoolId, categoryId } } }));
