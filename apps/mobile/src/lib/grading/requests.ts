import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { GRADING_PAGE_SIZE } from './keys';
import type {
  Assessment,
  AssessmentPage,
  AssessmentResults,
  AssessmentStatus,
  FamilyPeriodGrade,
  FamilyPeriodResult,
  FamilyResultPage,
  GradingCapabilities,
  ResultEntry,
  ResultsWritten,
  Rubric,
} from './types';

/**
 * One call per endpoint of grading, typed from the generated client. A student reads their own (no `studentId`), a guardian
 * names the child; the API authorizes every read.
 */

const child = (studentId: string | undefined) => (studentId ? { studentId } : {});

export const fetchCapabilities = (schoolId: string): Promise<GradingCapabilities> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/grading/capabilities', { params: { path: { schoolId } } })));

export const fetchResults = (schoolId: string, studentId: string | undefined, cursor?: string): Promise<FamilyResultPage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/grading/results', {
        params: { path: { schoolId }, query: { ...child(studentId), limit: GRADING_PAGE_SIZE, ...(cursor ? { cursor } : {}) } },
      }),
    ),
  );

export const fetchPeriodGrades = (schoolId: string, studentId: string | undefined): Promise<FamilyPeriodGrade[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/grading/period-grades', { params: { path: { schoolId }, query: child(studentId) } })));

export const fetchPeriodResults = (schoolId: string, studentId: string | undefined): Promise<FamilyPeriodResult[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/grading/period-results', { params: { path: { schoolId }, query: child(studentId) } })));

// --- the people who grade a class --------------------------------------------------------------------------------------------

export const fetchAssessments = (schoolId: string, classId: string, status: AssessmentStatus | null, cursor?: string, limit: number = GRADING_PAGE_SIZE): Promise<AssessmentPage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/classes/{classId}/assessments', {
        params: { path: { schoolId, classId }, query: { limit, ...(status ? { status } : {}), ...(cursor ? { cursor } : {}) } },
      }),
    ),
  );

/** The class's students and every result of one assessment, with the version of each and whether the caller may write. */
export const fetchAssessmentResults = (schoolId: string, classId: string, assessmentId: string): Promise<AssessmentResults> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/results', { params: { path: { schoolId, classId, assessmentId } } })),
  );

export const fetchRubric = (schoolId: string, rubricId: string): Promise<Rubric> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/grading/rubrics/{rubricId}', { params: { path: { schoolId, rubricId } } })));

/** Each entry carries the version the editor saw, so a retry is harmless and nothing newer is overwritten. No `Idempotency-Key`. */
export const writeResults = (schoolId: string, classId: string, assessmentId: string, entries: ResultEntry[]): Promise<ResultsWritten> =>
  request(async () =>
    unwrap(
      await api.PUT('/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/results', {
        params: { path: { schoolId, classId, assessmentId } },
        body: { entries },
      }),
    ),
  );

export const publishAssessment = (schoolId: string, classId: string, assessmentId: string): Promise<Assessment> =>
  request(async () =>
    unwrap(await api.POST('/api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/publish', { params: { path: { schoolId, classId, assessmentId } } })),
  );
