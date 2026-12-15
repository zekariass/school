import type { components } from "@school/api-client";

type S = components["schemas"];

export type Capabilities = S["LessonPlanCapabilities"];
export type Template = S["LessonPlanTemplate"];
export type TemplateField = S["LessonPlanTemplateField"];
export type Plan = S["LessonPlan"];
export type PlanSummary = S["LessonPlanSummary"];
export type PlanActions = S["LessonPlanActions"];
export type Review = S["LessonPlanReview"];
export type Revision = S["LessonPlanRevision"];
export type LinkedResource = S["LessonPlanResource"];
export type CreateRequest = S["LessonPlanCreateRequest"];
export type UpdateRequest = S["LessonPlanUpdateRequest"];
export type ReviewRequest = S["LessonPlanReviewRequest"];
export type WeekRequest = S["LessonPlanWeekRequest"];
export type WeekResult = S["LessonPlanWeekResult"];
export type SchoolTemplateRequest = S["LessonPlanTemplateRequest"];
export type LessonPlanReviewer = S["LessonPlanReviewer"];
export type ObjectiveTag = S["CurriculumObjectiveTag"];
export type Level = PlanSummary["planLevel"];
export type Status = PlanSummary["status"];
export type Decision = ReviewRequest["decision"];

export const LEVELS = ["ANNUAL", "TERM", "WEEKLY", "DAILY"] as const satisfies readonly Level[];
export const STATUSES = ["DRAFT", "SUBMITTED", "CHANGES_REQUESTED", "APPROVED", "ARCHIVED"] as const satisfies readonly Status[];

/** The API's limits, mirrored so a form says what is wrong beside the field (the API checks everything again). */
export const LIMITS = {
  title: 200,
  comment: 2000,
  activities: 30,
  minutesMin: 1,
  minutesMax: 600,
  resources: 20,
  objectives: 50,
} as const;
