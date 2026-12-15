import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';

import { LESSON_PLANS_PAGE_SIZE } from './keys';
import type { LessonPlan, LessonPlanCapabilities, LessonPlanPage, LessonPlanReviewRequest, LessonPlanUpdateRequest, PlansScope } from './types';

/**
 * One call per endpoint, typed from the generated client. Nothing here carries an `Idempotency-Key`: the phone never creates a
 * plan or a week of plans (that is the web editor); it reads, edits what the API says may be edited, submits and decides.
 */

export const fetchCapabilities = (schoolId: string): Promise<LessonPlanCapabilities> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/lesson-plans/capabilities', { params: { path: { schoolId } } })));

export const fetchPlans = (schoolId: string, scope: PlansScope, cursor?: string): Promise<LessonPlanPage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/lesson-plans', {
        params: { path: { schoolId }, query: { scope, limit: LESSON_PLANS_PAGE_SIZE, ...(cursor ? { cursor } : {}) } },
      }),
    ),
  );

export const fetchPlan = (schoolId: string, planId: string): Promise<LessonPlan> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/lesson-plans/{planId}', { params: { path: { schoolId, planId } } })));

export const updatePlan = (schoolId: string, planId: string, body: LessonPlanUpdateRequest): Promise<LessonPlan> =>
  request(async () => unwrap(await api.PATCH('/api/v1/schools/{schoolId}/lesson-plans/{planId}', { params: { path: { schoolId, planId } }, body })));

export const submitPlan = (schoolId: string, planId: string): Promise<LessonPlan> =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/lesson-plans/{planId}/submit', { params: { path: { schoolId, planId } } })));

export const reviewPlan = (schoolId: string, planId: string, body: LessonPlanReviewRequest): Promise<LessonPlan> =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/lesson-plans/{planId}/review', { params: { path: { schoolId, planId } }, body })));

export { assertOk };
