import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { GRADING_PAGE_SIZE } from './keys';
import type { FamilyPeriodGrade, FamilyPeriodResult, FamilyResultPage, GradingCapabilities } from './types';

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
