import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { CreateRequest, Level, ReviewRequest, Status, UpdateRequest, WeekRequest } from "./types";

/**
 * Lesson plans are staff-only text (titles, contents, review comments). They live in TanStack memory only, briefly (three
 * minutes after the screen is left), and never in storage, a URL (ids only), the document title, a toast or a log.
 */
export const LESSON_PLANS_GC_MS = 3 * 60_000;

export const LESSON_PLANS_PAGE = 20;
const PARENT_PAGE = 50;
const RESOURCE_PAGE = 20;

const api = () => getBrowserApi();

export interface ListFilters {
  scope: "ALL" | "MINE" | "TO_REVIEW";
  status?: Status;
  planLevel?: Level;
  classId?: string;
}

/** Query keys. Everything under one root (`lesson-plans`), in memory only. */
export const lpk = {
  all: ["lesson-plans"] as const,
  capabilities: (schoolId: string) => ["lesson-plans", schoolId, "capabilities"] as const,
  lists: (schoolId: string) => ["lesson-plans", schoolId, "list"] as const,
  list: (schoolId: string, filters: ListFilters) => ["lesson-plans", schoolId, "list", filters] as const,
  parents: (schoolId: string, level: Level, classId: string, subjectId: string) => ["lesson-plans", schoolId, "list", "parents", level, classId, subjectId] as const,
  plan: (schoolId: string, planId: string) => ["lesson-plans", schoolId, "plan", planId] as const,
  revision: (schoolId: string, planId: string, revision: number) => ["lesson-plans", schoolId, "plan", planId, "revision", revision] as const,
  objectives: (schoolId: string, planId: string) => ["lesson-plans", schoolId, "plan", planId, "objectives"] as const,
  templates: (schoolId: string, level: Level) => ["lesson-plans", schoolId, "templates", level] as const,
  resourceSearch: (schoolId: string, text: string) => ["lesson-plans", schoolId, "resource-search", text] as const,
  classes: (schoolId: string, mine: boolean) => ["lesson-plans", schoolId, "classes", mine] as const,
};

// --- reads ---------------------------------------------------------------------------------------------------

export const fetchCapabilities = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/lesson-plans/capabilities", { params: { path: { schoolId } } }));

export const fetchPlans = async (schoolId: string, filters: ListFilters, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/lesson-plans", {
      params: { path: { schoolId }, query: { ...filters, cursor, limit: LESSON_PLANS_PAGE } },
    }),
  );

/** The caller's own plans of one level, class and subject: what a new plan may hang under (the newest 50). */
export const fetchParentChoices = async (schoolId: string, planLevel: Level, classId: string, subjectId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/lesson-plans", {
      params: { path: { schoolId }, query: { scope: "MINE", planLevel, classId, subjectId, limit: PARENT_PAGE } },
    }),
  );

export const fetchPlan = async (schoolId: string, planId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/lesson-plans/{planId}", { params: { path: { schoolId, planId } } }));

export const fetchRevision = async (schoolId: string, planId: string, revision: number) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/lesson-plans/{planId}/revisions/{revision}", { params: { path: { schoolId, planId, revision } } }));

export const fetchObjectives = async (schoolId: string, planId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/lesson-plans/{planId}/objectives", { params: { path: { schoolId, planId } } }));

export const fetchTemplates = async (schoolId: string, planLevel: Level) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/lesson-plan-templates", { params: { path: { schoolId }, query: { planLevel } } }));

/** Published library resources the caller may read whose title matches (the library's own rules decide). */
export const searchResources = async (schoolId: string, q: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/library/resources", { params: { path: { schoolId }, query: { q, limit: RESOURCE_PAGE } } }));

// --- writes (only the two creates are @Idempotent in the API and carry a key) --------------------------------------

export const createPlan = async (schoolId: string, body: CreateRequest, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/lesson-plans", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const planWeek = async (schoolId: string, body: WeekRequest, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/lesson-plans/week", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const updatePlan = async (schoolId: string, planId: string, body: UpdateRequest) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/lesson-plans/{planId}", { params: { path: { schoolId, planId } }, body }));

export const deletePlan = async (schoolId: string, planId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/lesson-plans/{planId}", { params: { path: { schoolId, planId } } }));

export const submitPlan = async (schoolId: string, planId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/lesson-plans/{planId}/submit", { params: { path: { schoolId, planId } } }));

export const reviewPlan = async (schoolId: string, planId: string, body: ReviewRequest) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/lesson-plans/{planId}/review", { params: { path: { schoolId, planId } }, body }));

export const archivePlan = async (schoolId: string, planId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/lesson-plans/{planId}/archive", { params: { path: { schoolId, planId } } }));

export const replaceObjectives = async (schoolId: string, planId: string, objectiveIds: string[]) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/lesson-plans/{planId}/objectives", { params: { path: { schoolId, planId } }, body: { objectiveIds } }));

export const replaceResources = async (schoolId: string, planId: string, resourceIds: string[]) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/lesson-plans/{planId}/resources", { params: { path: { schoolId, planId } }, body: { resourceIds } }));
