/**
 * Catalog keys by enum value. Written out (not built with a template string) so the type checker verifies the shape and a test
 * checks that every key exists in `mobile.lessonPlans.*` in en and am.
 */
import type { NewPlanProblem } from './create';
import type { LessonPlanDecision, LessonPlanLevel, LessonPlanStatus, PlansScope } from './types';

export const STATUS_LABEL = {
  DRAFT: 'mobile.lessonPlans.status.draft',
  SUBMITTED: 'mobile.lessonPlans.status.submitted',
  CHANGES_REQUESTED: 'mobile.lessonPlans.status.changesRequested',
  APPROVED: 'mobile.lessonPlans.status.approved',
  ARCHIVED: 'mobile.lessonPlans.status.archived',
} as const satisfies Record<LessonPlanStatus, string>;

export const LEVEL_LABEL = {
  ANNUAL: 'mobile.lessonPlans.level.annual',
  TERM: 'mobile.lessonPlans.level.term',
  WEEKLY: 'mobile.lessonPlans.level.weekly',
  DAILY: 'mobile.lessonPlans.level.daily',
} as const satisfies Record<LessonPlanLevel, string>;

export const SCOPE_LABEL = {
  MINE: 'mobile.lessonPlans.scope.mine',
  TO_REVIEW: 'mobile.lessonPlans.scope.review',
  ALL: 'mobile.lessonPlans.scope.all',
} as const satisfies Record<PlansScope, string>;

export const DECISION_LABEL = {
  APPROVED: 'mobile.lessonPlans.review.approve',
  CHANGES_REQUESTED: 'mobile.lessonPlans.review.requestChanges',
} as const satisfies Record<LessonPlanDecision, string>;

export const EMPTY_LABEL = {
  MINE: 'mobile.lessonPlans.empty.mine',
  TO_REVIEW: 'mobile.lessonPlans.empty.review',
  ALL: 'mobile.lessonPlans.empty.all',
} as const satisfies Record<PlansScope, string>;

export const NEW_PLAN_PROBLEM_LABEL = {
  classRequired: 'mobile.lessonPlans.newPlan.problems.classRequired',
  subjectRequired: 'mobile.lessonPlans.newPlan.problems.subjectRequired',
  titleRequired: 'mobile.lessonPlans.newPlan.problems.titleRequired',
  titleTooLong: 'mobile.lessonPlans.newPlan.problems.titleTooLong',
  periodRequired: 'mobile.lessonPlans.newPlan.problems.periodRequired',
  weekRequired: 'mobile.lessonPlans.newPlan.problems.weekRequired',
  dateRequired: 'mobile.lessonPlans.newPlan.problems.dateRequired',
} as const satisfies Record<NewPlanProblem, string>;
