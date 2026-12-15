import type { components } from '@school/api-client';

type S = components['schemas'];

export type LessonPlanCapabilities = S['LessonPlanCapabilities'];
export type LessonPlanTemplate = S['LessonPlanTemplate'];
export type LessonPlanTemplateField = S['LessonPlanTemplateField'];
export type LessonPlan = S['LessonPlan'];
export type LessonPlanSummary = S['LessonPlanSummary'];
export type LessonPlanPage = S['CursorPageLessonPlanSummary'];
export type LessonPlanActions = S['LessonPlanActions'];
export type LessonPlanReview = S['LessonPlanReview'];
export type LessonPlanUpdateRequest = S['LessonPlanUpdateRequest'];
export type LessonPlanReviewRequest = S['LessonPlanReviewRequest'];
export type LessonPlanLevel = LessonPlanSummary['planLevel'];
export type LessonPlanStatus = LessonPlanSummary['status'];
export type LessonPlanDecision = LessonPlanReviewRequest['decision'];

/** The lists the phone offers, from the capabilities: the person's own, the queue to decide, everything they may read. */
export type PlansScope = 'MINE' | 'TO_REVIEW' | 'ALL';
