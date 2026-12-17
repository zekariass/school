import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';

import { LESSON_PLANS_PAGE_SIZE } from './keys';
import type {
  ClassChoice,
  LessonPlan,
  LessonPlanCapabilities,
  LessonPlanCreateRequest,
  LessonPlanLevel,
  LessonPlanPage,
  LessonPlanReviewRequest,
  LessonPlanTemplate,
  LessonPlanUpdateRequest,
  PeriodChoice,
  PlansScope,
  SubjectChoice,
} from './types';

/**
 * One call per endpoint, typed from the generated client. Only `createPlan` carries an `Idempotency-Key` (the one create the phone
 * makes; "plan this week" stays on the web); everything else reads, edits what the API says may be edited, submits, decides,
 * archives or deletes.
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

export const archivePlan = (schoolId: string, planId: string): Promise<LessonPlan> =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/lesson-plans/{planId}/archive', { params: { path: { schoolId, planId } } })));

/** Only a never-submitted plan can go (`actions.canDelete`); the API answers 409 `lesson_plan.has_history` otherwise. */
export const deletePlan = (schoolId: string, planId: string): Promise<void> =>
  request(async () => assertOk(await api.DELETE('/api/v1/schools/{schoolId}/lesson-plans/{planId}', { params: { path: { schoolId, planId } } })));

/** A new draft. The caller keeps the same key while the same body is retried (`keyFor`), a new one for a new body. */
export const createPlan = (schoolId: string, body: LessonPlanCreateRequest, idempotencyKey: string): Promise<LessonPlan> =>
  request(async () =>
    unwrap(await api.POST('/api/v1/schools/{schoolId}/lesson-plans', { params: { path: { schoolId } }, headers: { 'Idempotency-Key': idempotencyKey }, body })),
  );

// --- what a new plan's form chooses from ---------------------------------------------------------------------------

/** The active classes the person teaches (one page of up to 100: a teacher has far fewer). */
export const fetchMyClasses = (schoolId: string): Promise<ClassChoice[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/classes', { params: { path: { schoolId }, query: { status: 'ACTIVE', mine: true, limit: 100 } } })).items);

export const fetchSubjects = (schoolId: string): Promise<SubjectChoice[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/subjects', { params: { path: { schoolId } } })));

export const fetchPeriods = (schoolId: string, yearId: string): Promise<PeriodChoice[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/academic-years/{yearId}/periods', { params: { path: { schoolId, yearId } } })));

/** The formats the school offers for a level (its default marked `isDefault`). */
export const fetchTemplates = (schoolId: string, planLevel: LessonPlanLevel): Promise<LessonPlanTemplate[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/lesson-plan-templates', { params: { path: { schoolId }, query: { planLevel } } })));

/** The person's own plans of one level, class and subject: what a new plan may hang under (the newest 50). */
export const fetchParentChoices = (schoolId: string, planLevel: LessonPlanLevel, classId: string, subjectId: string): Promise<LessonPlanPage> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/lesson-plans', { params: { path: { schoolId }, query: { scope: 'MINE', planLevel, classId, subjectId, limit: 50 } } })),
  );

// --- print ---------------------------------------------------------------------------------------------------------

/**
 * The PDF of a plan in its format's layout, made by the API on demand (never stored there). Only for the share flow
 * (`share.ts`): the bytes are never put in a query, a state or a log.
 */
export const fetchPlanPdf = (schoolId: string, planId: string, language: string): Promise<ArrayBuffer> =>
  request(
    async () =>
      unwrap(
        await api.GET('/api/v1/schools/{schoolId}/lesson-plans/{planId}/pdf', { params: { path: { schoolId, planId }, query: { language } }, parseAs: 'arrayBuffer' }),
      ) as unknown as ArrayBuffer,
  );

export { assertOk };
