/**
 * Catalog keys by enum value, written out so the type checker verifies them and a test checks that each exists in en and am.
 * The result screens use the `family.grading.*` messages they share with the web.
 */
import type { EntryProblem, MarkKind } from './marks';
import type { AssessmentStatus, AssessmentType, FamilyPeriodResult } from './types';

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

export const ASSESSMENT_STATUS_LABEL = {
  DRAFT: 'school.grading.status.DRAFT',
  OPEN: 'school.grading.status.OPEN',
  GRADING: 'school.grading.status.GRADING',
  PUBLISHED: 'school.grading.status.PUBLISHED',
} as const satisfies Record<AssessmentStatus, string>;

export const MARK_KIND_LABEL = {
  marked: 'school.grading.mark.statuses.marked',
  absent: 'school.grading.mark.statuses.absent',
  excused: 'school.grading.mark.statuses.excused',
  none: 'school.grading.mark.statuses.none',
} as const satisfies Record<MarkKind, string>;

export const ENTRY_PROBLEM_LABEL = {
  nothingToSave: 'mobile.grading.teacher.nothingToSave',
  scoreInvalid: 'school.grading.mark.scoreInvalid',
  rubricIncomplete: 'school.grading.mark.rubricIncomplete',
  rubricMissing: 'school.grading.mark.rubricMissing',
  feedbackTooLong: 'school.grading.mark.feedbackTooLong',
} as const satisfies Record<EntryProblem, string>;

/** The sentence for the API's code of a refused entry; an unknown code gets the general one. */
export function rejectionLabel(code: string | undefined) {
  switch (code) {
    case 'grading.score_out_of_range':
      return 'school.grading.grid.rejected.scoreOutOfRange' as const;
    case 'grading.score_invalid':
      return 'school.grading.grid.rejected.scoreInvalid' as const;
    case 'grading.student_not_in_class':
      return 'school.grading.grid.rejected.studentNotInClass' as const;
    case 'grading.result_invalid':
      return 'school.grading.grid.rejected.resultInvalid' as const;
    case 'grading.rubric_score_invalid':
      return 'school.grading.grid.rejected.rubricScoreInvalid' as const;
    default:
      return 'school.grading.grid.rejected.other' as const;
  }
}
