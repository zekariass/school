import { getBrowserApi } from "@/lib/api-client";
import { isProblemDetail } from "@school/api-client";
import { ApiRequestError, ensureOk, retryAfterOf, unwrap } from "@/lib/api-error";
import type {
  AmendmentRequest,
  AssessmentCreate,
  AssessmentStatus,
  AssessmentUpdate,
  OverrideReason,
  PeriodResultUpdate,
  PlanChangeReason,
  PlanRequest,
  PlanUpdateRequest,
  ReopenReason,
  ResultEntry,
  RubricRequest,
  SchemeRequest,
  UnpublishReason,
} from "./types";
import { stepUpFetch } from "@/lib/step-up";

/** Page size of the assessment list and of a family's results ("Load more"). */
export const GRADING_PAGE = 20;

/** The most results one bulk write may carry (the API answers each of them on its own). */
export const MAX_ENTRIES_PER_CALL = 200;

/**
 * Marks, feedback and names are children's data: they live in TanStack memory only and only briefly after the screen that used
 * them is gone (three minutes), never in storage, a URL, a title or a log.
 */
export const GRADING_GC_MS = 3 * 60_000;

const api = () => getBrowserApi();

/** Query keys. Everything under one root (`grading`), in memory only. */
export const gk = {
  all: ["grading"] as const,
  /** What the caller may do with grading in the school (the navigation and the class tab ask it). */
  capabilities: (schoolId: string) => ["grading", schoolId, "capabilities"] as const,
  /** Prefix of everything read for one class (the grid, the lists, the period lines). */
  classAll: (schoolId: string, classId: string) => ["grading", schoolId, "class", classId] as const,
  assessments: (schoolId: string, classId: string, status: string) => ["grading", schoolId, "class", classId, "assessments", status] as const,
  gradebook: (schoolId: string, classId: string, subjectId: string, periodId: string) =>
    ["grading", schoolId, "class", classId, "gradebook", subjectId, periodId] as const,
  assessmentResults: (schoolId: string, classId: string, assessmentId: string) => ["grading", schoolId, "class", classId, "results", assessmentId] as const,
  periodGrades: (schoolId: string, classId: string, subjectId: string, periodId: string) =>
    ["grading", schoolId, "class", classId, "period-grades", subjectId, periodId] as const,
  objectives: (schoolId: string, classId: string, assessmentId: string) => ["grading", schoolId, "class", classId, "objectives", assessmentId] as const,
  objectiveSearch: (schoolId: string, text: string) => ["grading", schoolId, "objective-search", text] as const,
  schemes: (schoolId: string) => ["grading", schoolId, "schemes"] as const,
  rubrics: (schoolId: string) => ["grading", schoolId, "rubrics"] as const,
  familyResults: (schoolId: string, studentId: string) => ["grading", schoolId, "family", studentId, "results"] as const,
  familyPeriods: (schoolId: string, studentId: string) => ["grading", schoolId, "family", studentId, "period-grades"] as const,
  familyPeriodResults: (schoolId: string, studentId: string) => ["grading", schoolId, "family", studentId, "period-results"] as const,
  plans: (schoolId: string, classId: string, subjectId: string, periodId: string) => ["grading", schoolId, "class", classId, "plans", subjectId, periodId] as const,
  marklists: (schoolId: string, classId: string, subjectId: string, periodId: string) =>
    ["grading", schoolId, "class", classId, "marklists", subjectId, periodId] as const,
  marklist: (schoolId: string, classId: string, marklistId: string) => ["grading", schoolId, "class", classId, "marklist", marklistId] as const,
  statistics: (schoolId: string, classId: string, marklistId: string) => ["grading", schoolId, "class", classId, "statistics", marklistId] as const,
  amendments: (schoolId: string, classId: string, marklistId: string) => ["grading", schoolId, "class", classId, "amendments", marklistId] as const,
  periodResults: (schoolId: string, classId: string, periodId: string) => ["grading", schoolId, "class", classId, "period-results", periodId] as const,
};

// --- reads -------------------------------------------------------------------------------------

export const fetchCapabilities = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/grading/capabilities", { params: { path: { schoolId } } }));

export const fetchAssessments = async (schoolId: string, classId: string, status?: AssessmentStatus, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/assessments", {
      params: { path: { schoolId, classId }, query: { status, cursor, limit: GRADING_PAGE } },
    }),
  );

export const fetchGradebook = async (schoolId: string, classId: string, subjectId?: string, academicPeriodId?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/gradebook", {
      params: { path: { schoolId, classId }, query: { subjectId: subjectId || undefined, academicPeriodId: academicPeriodId || undefined } },
    }),
  );

export const fetchAssessmentResults = async (schoolId: string, classId: string, assessmentId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/results", {
      params: { path: { schoolId, classId, assessmentId } },
    }),
  );

export const fetchPeriodGrades = async (schoolId: string, classId: string, subjectId: string, academicPeriodId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/period-grades", {
      params: { path: { schoolId, classId }, query: { subjectId, academicPeriodId } },
    }),
  );

export const fetchObjectives = async (schoolId: string, classId: string, assessmentId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/objectives", {
      params: { path: { schoolId, classId, assessmentId } },
    }),
  );

export const searchObjectives = async (schoolId: string, q: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/objectives/search", { params: { path: { schoolId }, query: { q, limit: 20 } } }));

export const fetchSchemes = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/grading/schemes", { params: { path: { schoolId } } }));

export const fetchRubrics = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/grading/rubrics", { params: { path: { schoolId } } }));

/** A family reads the published results of one child (a student reads their own: no `studentId`). */
export const fetchFamilyResults = async (schoolId: string, studentId: string | undefined, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/grading/results", {
      params: { path: { schoolId }, query: { studentId, cursor, limit: GRADING_PAGE } },
    }),
  );

export const fetchFamilyPeriodGrades = async (schoolId: string, studentId: string | undefined) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/grading/period-grades", { params: { path: { schoolId }, query: { studentId } } }));

// --- assessments -------------------------------------------------------------------------------

/** Creating carries an `Idempotency-Key` (the same while the same form is retried). */
export const createAssessment = async (schoolId: string, classId: string, body: AssessmentCreate, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/assessments", {
      params: { path: { schoolId, classId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateAssessment = async (schoolId: string, classId: string, assessmentId: string, body: AssessmentUpdate) =>
  unwrap(
    await api().PATCH("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}", {
      params: { path: { schoolId, classId, assessmentId } },
      body,
    }),
  );

export const deleteAssessment = async (schoolId: string, classId: string, assessmentId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}", { params: { path: { schoolId, classId, assessmentId } } }));

export const publishAssessment = async (schoolId: string, classId: string, assessmentId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/publish", {
      params: { path: { schoolId, classId, assessmentId } },
    }),
  );

export const unpublishAssessment = async (schoolId: string, classId: string, assessmentId: string, reasonCode: UnpublishReason) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/unpublish", {
      params: { path: { schoolId, classId, assessmentId } },
      body: { reasonCode },
    }),
  );

/** The bulk write: up to `MAX_ENTRIES_PER_CALL` results, each answered on its own (no `Idempotency-Key`: a retry is UNCHANGED). */
export const writeResults = async (schoolId: string, classId: string, assessmentId: string, entries: ResultEntry[]) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/results", {
      params: { path: { schoolId, classId, assessmentId } },
      body: { entries },
    }),
  );

export const replaceObjectives = async (schoolId: string, classId: string, assessmentId: string, objectiveIds: string[]) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/objectives", {
      params: { path: { schoolId, classId, assessmentId } },
      body: { objectiveIds },
    }),
  );

// --- period grades -----------------------------------------------------------------------------

export const computePeriodGrades = async (schoolId: string, classId: string, subjectId: string, academicPeriodId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/period-grades/compute", {
      params: { path: { schoolId, classId } },
      body: { subjectId, academicPeriodId },
    }),
  );

export const publishPeriodGrades = async (schoolId: string, classId: string, subjectId: string, academicPeriodId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/period-grades/publish", {
      params: { path: { schoolId, classId } },
      body: { subjectId, academicPeriodId },
    }),
  );

export const unpublishPeriodGrades = async (schoolId: string, classId: string, subjectId: string, academicPeriodId: string, reasonCode: UnpublishReason) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/period-grades/unpublish", {
      params: { path: { schoolId, classId } },
      body: { subjectId, academicPeriodId, reasonCode },
    }),
  );

export const overridePeriodGrade = async (
  schoolId: string,
  classId: string,
  periodGradeId: string,
  body: { finalScore: number; reasonCode: OverrideReason; expectedVersion?: number },
) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/period-grades/{periodGradeId}/override", {
      params: { path: { schoolId, classId, periodGradeId } },
      body,
    }),
  );

export const clearPeriodOverride = async (schoolId: string, classId: string, periodGradeId: string) =>
  unwrap(
    await api().DELETE("/api/v1/schools/{schoolId}/classes/{classId}/period-grades/{periodGradeId}/override", {
      params: { path: { schoolId, classId, periodGradeId } },
    }),
  );

export const commentPeriodGrade = async (schoolId: string, classId: string, periodGradeId: string, teacherComment: string) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/period-grades/{periodGradeId}/comment", {
      params: { path: { schoolId, classId, periodGradeId } },
      body: { teacherComment },
    }),
  );

// --- schemes and rubrics (school administrators) ----------------------------------------------

export const createScheme = async (schoolId: string, body: SchemeRequest, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/grading/schemes", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const copyTemplate = async (schoolId: string, templateId: string, name: string | undefined, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/grading/schemes/from-template/{templateId}", {
      params: { path: { schoolId, templateId } },
      headers: { "Idempotency-Key": key },
      body: name ? { name } : {},
    }),
  );

export const updateScheme = async (schoolId: string, schemeId: string, body: SchemeRequest) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/grading/schemes/{schemeId}", { params: { path: { schoolId, schemeId } }, body }));

export const setDefaultScheme = async (schoolId: string, schemeId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/grading/schemes/{schemeId}/default", { params: { path: { schoolId, schemeId } } }));

export const deleteScheme = async (schoolId: string, schemeId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/grading/schemes/{schemeId}", { params: { path: { schoolId, schemeId } } }));

export const createRubric = async (schoolId: string, body: RubricRequest, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/grading/rubrics", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const updateRubric = async (schoolId: string, rubricId: string, body: RubricRequest) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/grading/rubrics/{rubricId}", { params: { path: { schoolId, rubricId } }, body }));

export const deleteRubric = async (schoolId: string, rubricId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/grading/rubrics/{rubricId}", { params: { path: { schoolId, rubricId } } }));

// --- assessment plans (M40) --------------------------------------------------------------------

export const fetchPlans = async (schoolId: string, classId: string, subjectId: string, academicPeriodId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/assessment-plans", {
      params: { path: { schoolId, classId }, query: { subjectId, academicPeriodId } },
    }),
  );

/** Creating carries an `Idempotency-Key` (the same while the same form is retried). */
export const createPlan = async (schoolId: string, classId: string, body: PlanRequest, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/assessment-plans", {
      params: { path: { schoolId, classId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updatePlan = async (schoolId: string, classId: string, planId: string, body: PlanUpdateRequest) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/assessment-plans/{planId}", {
      params: { path: { schoolId, classId, planId } },
      body,
    }),
  );

export const activatePlan = async (schoolId: string, classId: string, planId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/assessment-plans/{planId}/activate", {
      params: { path: { schoolId, classId, planId } },
    }),
  );

export const deletePlan = async (schoolId: string, classId: string, planId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/classes/{classId}/assessment-plans/{planId}", { params: { path: { schoolId, classId, planId } } }));

/** Puts an assessment into a component of its subject's plan, or takes it out (no `componentId`). */
export const putAssessmentComponent = async (schoolId: string, classId: string, assessmentId: string, componentId: string | undefined, reasonCode?: PlanChangeReason) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/component", {
      params: { path: { schoolId, classId, assessmentId } },
      body: { ...(componentId ? { componentId } : {}), ...(reasonCode ? { reasonCode } : {}) },
    }),
  );

// --- marklists ---------------------------------------------------------------------------------

export const fetchMarklists = async (schoolId: string, classId: string, subjectId: string, academicPeriodId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/marklists", {
      params: { path: { schoolId, classId }, query: { subjectId, academicPeriodId } },
    }),
  );

export const fetchMarklist = async (schoolId: string, classId: string, marklistId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}", { params: { path: { schoolId, classId, marklistId } } }));

export const openMarklist = async (schoolId: string, classId: string, subjectId: string, academicPeriodId: string, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists", {
      params: { path: { schoolId, classId } },
      headers: { "Idempotency-Key": key },
      body: { subjectId, academicPeriodId },
    }),
  );

export type MarklistStep = "submit" | "approve" | "publish";

export async function stepMarklist(schoolId: string, classId: string, marklistId: string, step: MarklistStep) {
  const params = { path: { schoolId, classId, marklistId } };
  switch (step) {
    case "submit":
      return unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/submit", { params }));
    case "approve":
      return unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/approve", { params }));
    case "publish":
      return unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/publish", { params }));
  }
}

export const reopenMarklist = async (schoolId: string, classId: string, marklistId: string, reasonCode: ReopenReason) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/reopen", {
      params: { path: { schoolId, classId, marklistId } },
      body: { reasonCode },
    }),
  );

export const unpublishMarklist = async (schoolId: string, classId: string, marklistId: string, reasonCode: UnpublishReason) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/unpublish", {
      params: { path: { schoolId, classId, marklistId } },
      body: { reasonCode },
    }),
  );

export const fetchStatistics = async (schoolId: string, classId: string, marklistId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/statistics", {
      params: { path: { schoolId, classId, marklistId } },
    }),
  );

// --- amendments --------------------------------------------------------------------------------

export const fetchAmendments = async (schoolId: string, classId: string, marklistId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/amendments", {
      params: { path: { schoolId, classId, marklistId } },
    }),
  );

export const requestAmendment = async (schoolId: string, classId: string, marklistId: string, body: AmendmentRequest, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/amendments", {
      params: { path: { schoolId, classId, marklistId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export async function decideAmendment(schoolId: string, classId: string, marklistId: string, amendmentId: string, decision: "approve" | "reject") {
  const params = { path: { schoolId, classId, marklistId, amendmentId } };
  return decision === "approve"
    ? unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/amendments/{amendmentId}/approve", { params }))
    : unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/amendments/{amendmentId}/reject", { params }));
}

// --- period results ----------------------------------------------------------------------------

export const fetchPeriodResults = async (schoolId: string, classId: string, academicPeriodId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/period-results", {
      params: { path: { schoolId, classId }, query: { academicPeriodId } },
    }),
  );

export const computePeriodResults = async (schoolId: string, classId: string, academicPeriodId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/period-results/compute", {
      params: { path: { schoolId, classId } },
      body: { academicPeriodId },
    }),
  );

export const publishPeriodResults = async (schoolId: string, classId: string, academicPeriodId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/period-results/publish", {
      params: { path: { schoolId, classId } },
      body: { academicPeriodId },
    }),
  );

export const unpublishPeriodResults = async (schoolId: string, classId: string, academicPeriodId: string, reasonCode: UnpublishReason) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/period-results/unpublish", {
      params: { path: { schoolId, classId } },
      body: { academicPeriodId, reasonCode },
    }),
  );

export const updatePeriodResult = async (schoolId: string, classId: string, resultId: string, body: PeriodResultUpdate) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/period-results/{resultId}", {
      params: { path: { schoolId, classId, resultId } },
      body,
    }),
  );

/** A family reads the published period results of one child (a student reads their own: no `studentId`). */
export const fetchFamilyPeriodResults = async (schoolId: string, studentId: string | undefined) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/grading/period-results", { params: { path: { schoolId }, query: { studentId } } }));

// --- CSV exports (audited and rate limited by the API) -----------------------------------------

/**
 * One CSV download through the BFF: the browser never holds a token, `no-store` because the file is per user and audited.
 * A refusal throws `ApiRequestError` with the API's problem and, for 429, the `Retry-After` seconds.
 */
async function downloadCsv(path: string): Promise<Blob> {
  const response = await stepUpFetch(`${window.location.origin}/api/bff/api/v1${path}`, {
    cache: "no-store",
    headers: { Accept: "text/csv, application/problem+json", "Accept-Language": document.documentElement.lang || "en" },
  });
  if (!response.ok) {
    let problem: unknown;
    try {
      problem = await response.json();
    } catch {
      problem = undefined;
    }
    throw new ApiRequestError(response.status, isProblemDetail(problem) ? problem : undefined, retryAfterOf(response));
  }
  return response.blob();
}

const classPath = (schoolId: string, classId: string) => `/schools/${encodeURIComponent(schoolId)}/classes/${encodeURIComponent(classId)}`;

export const downloadMarklistCsv = (schoolId: string, classId: string, marklistId: string) =>
  downloadCsv(`${classPath(schoolId, classId)}/marklists/${encodeURIComponent(marklistId)}/report.csv`);

export const downloadPeriodResultsCsv = (schoolId: string, classId: string, academicPeriodId: string) =>
  downloadCsv(`${classPath(schoolId, classId)}/period-results/report.csv?academicPeriodId=${encodeURIComponent(academicPeriodId)}`);
