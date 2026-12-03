/**
 * Catalog keys by enum value, written out so the type checker verifies them and a test checks that each exists in en and am.
 * The result screens use the `family.grading.*` messages they share with the web.
 */
import type { AssessmentType, FamilyPeriodResult } from './types';

export const ASSESSMENT_TYPE_LABEL = {
  QUIZ: 'school.grading.types.QUIZ',
  EXAM: 'school.grading.types.EXAM',
  ASSIGNMENT: 'school.grading.types.ASSIGNMENT',
  PROJECT: 'school.grading.types.PROJECT',
  PARTICIPATION: 'school.grading.types.PARTICIPATION',
  CUSTOM: 'school.grading.types.CUSTOM',
} as const satisfies Record<AssessmentType, string>;

export const PROMOTION_LABEL = {
  PROMOTED: 'family.grading.overall.promotion.PROMOTED',
  REPEAT: 'family.grading.overall.promotion.REPEAT',
  CONDITIONAL: 'family.grading.overall.promotion.CONDITIONAL',
} as const satisfies Record<Exclude<FamilyPeriodResult['promotionDecision'], 'NONE'>, string>;
