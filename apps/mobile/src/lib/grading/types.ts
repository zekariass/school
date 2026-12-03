import type { components } from '@school/api-client';

type S = components['schemas'];

export type GradingCapabilities = S['GradingCapabilities'];
export type FamilyResult = S['GradingFamilyResult'];
export type FamilyResultPage = S['CursorPageGradingFamilyResult'];
export type FamilyPeriodGrade = S['GradingFamilyPeriodGrade'];
export type FamilyPeriodResult = S['GradingFamilyPeriodResult'];
export type AssessmentType = FamilyResult['assessmentType'];
