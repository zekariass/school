import type { components } from '@school/api-client';

type S = components['schemas'];

export type GradingCapabilities = S['GradingCapabilities'];
export type FamilyResult = S['GradingFamilyResult'];
export type FamilyResultPage = S['CursorPageGradingFamilyResult'];
export type FamilyPeriodGrade = S['GradingFamilyPeriodGrade'];
export type FamilyPeriodResult = S['GradingFamilyPeriodResult'];
export type AssessmentType = FamilyResult['assessmentType'];

export type Assessment = S['GradingAssessment'];
export type AssessmentStatus = Assessment['status'];
export type AssessmentPage = S['CursorPageGradingAssessment'];
export type AssessmentResults = S['GradingAssessmentResults'];
export type GradingStudent = S['GradingGradebookStudent'];
export type GradingResult = S['GradingResult'];
export type ResultEntry = S['GradingResultEntry'];
export type ResultOutcome = S['GradingResultOutcome'];
export type ResultsWritten = S['GradingResultsWritten'];
export type RubricScoreEntry = S['GradingRubricScoreEntry'];
export type Rubric = S['GradingRubric'];
