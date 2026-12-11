import type { components } from '@school/api-client';

type S = components['schemas'];

// --- the family's side -----------------------------------------------------------------------------------------------
export type FamilyRequest = S['TutoringHomeRequest'];
export type FamilyRequestPage = S['CursorPageTutoringHomeRequest'];
export type FamilyLearner = S['TutoringHomeFamilyLearner'];
export type HomeRequestCreate = S['TutoringHomeRequestCreate'];
export type HomeRequestCreated = S['TutoringHomeRequestCreated'];

// --- the tutor's side --------------------------------------------------------------------------------------------------
export type TutorRequest = S['TutoringHomeTutorRequest'];
export type TutorRequestPage = S['CursorPageTutoringHomeTutorRequest'];
export type TutorLearner = S['TutoringHomeTutorLearner'];

// --- both ---------------------------------------------------------------------------------------------------------------
export type HomeStatus = NonNullable<FamilyRequest['status']>;
export type HomeReason = NonNullable<FamilyRequest['reasonCode']>;
export type ClosedBy = NonNullable<FamilyRequest['closedBy']>;
export type AgeBand = NonNullable<TutorLearner['ageBand']>;
export type HomeTime = S['TutoringHomeTime'];
export type TimeOption = S['TutoringHomeTimeOption'];
export type HomeAddress = S['TutoringHomeAddress'];

export const HOME_STATUSES = ['REQUESTED', 'ACCEPTED', 'DECLINED', 'PROPOSED', 'COMPLETED', 'CANCELLED'] as const satisfies readonly HomeStatus[];
export const AGE_BANDS = ['UNDER_6', 'FROM_6_TO_9', 'FROM_10_TO_13', 'FROM_14_TO_17', 'ADULT', 'UNKNOWN'] as const satisfies readonly AgeBand[];

/** The reasons offered to each side: closed lists (the API takes any code of its enum and records it; EXPIRED is the system's own). */
export const FAMILY_REASONS = ['CHANGED_MIND', 'FOUND_ANOTHER_TUTOR', 'TIMES_DONT_FIT', 'OTHER'] as const satisfies readonly HomeReason[];
export const TUTOR_DECLINE_REASONS = ['NOT_AVAILABLE', 'OUTSIDE_AREA', 'SUBJECT_NOT_OFFERED', 'TIMES_DONT_FIT', 'OTHER'] as const satisfies readonly HomeReason[];
export const TUTOR_CANCEL_REASONS = ['UNAVAILABLE', 'TIMES_DONT_FIT', 'OTHER'] as const satisfies readonly HomeReason[];
/** Every code the screens have words for (a person's, and the system's EXPIRED). */
export const ALL_REASONS = ['NOT_AVAILABLE', 'OUTSIDE_AREA', 'SUBJECT_NOT_OFFERED', 'TIMES_DONT_FIT', 'CHANGED_MIND', 'FOUND_ANOTHER_TUTOR', 'UNAVAILABLE', 'OTHER', 'EXPIRED'] as const satisfies readonly HomeReason[];

/** Compile-time proof that a list is the whole union: a new code of the API fails the build here until the screens have words for it. */
type Whole<Union extends string, List extends readonly string[]> = [Exclude<Union, List[number]>] extends [never] ? true : never;
export const _statusesAreWhole: Whole<HomeStatus, typeof HOME_STATUSES> = true;
export const _bandsAreWhole: Whole<AgeBand, typeof AGE_BANDS> = true;
export const _reasonsAreWhole: Whole<HomeReason, typeof ALL_REASONS> = true;
