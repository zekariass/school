import type { components, paths } from '@school/api-client';

type S = components['schemas'];

// --- the family ------------------------------------------------------------------------------------------------------------
export type GroupClass = S['TutoringGroupClass'];
export type GroupClassCard = S['TutoringGroupClassCard'];
export type GroupClassPage = S['TutoringGroupClassPage'];
export type WeeklyTime = S['TutoringGroupWeeklyTime'];
export type GroupTutor = S['TutoringGroupTutor'];
export type GroupEnrolment = S['TutoringGroupEnrolment'];
export type GroupEnrolmentPage = S['CursorPageTutoringGroupEnrolment'];
export type GroupEnrolmentHeld = S['TutoringGroupEnrolmentHeld'];
export type GroupEnrolmentCreate = S['TutoringGroupEnrolmentCreateRequest'];
export type GroupSession = S['TutoringGroupSession'];
export type SessionStatus = NonNullable<GroupSession['status']>;
export type EnrolmentStatus = NonNullable<GroupEnrolment['status']>;
export type SectionStatus = NonNullable<GroupEnrolment['sectionStatus']>;
export type GroupRefund = S['TutoringRefundView'];
export type GroupReceipt = S['TutoringGroupReceipt'];

export type AgeGroup = NonNullable<GroupClass['ageGroups']>[number];
export type MediaFormat = NonNullable<GroupClass['mediaFormat']>;
export type GroupSearchParams = Omit<NonNullable<paths['/api/v1/tutoring/group-classes']['get']['parameters']['query']>, 'cursor' | 'limit'>;

/** The children's age groups of a class, youngest first (a class is for adults OR for children, D64). */
export const CHILD_AGE_GROUPS = ['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY'] as const satisfies readonly AgeGroup[];
export const ALL_AGE_GROUPS = ['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT'] as const satisfies readonly AgeGroup[];

export type EnrolmentScope = 'UPCOMING' | 'PAST';

/** The reason codes a family may give to cancel a place: the lessons' list (the API checks it). */
export type FamilyCancelRequest = S['TutoringFamilyCancelRequest'];
export type TutorCancelRequest = S['TutoringTutorCancelRequest'];

// --- the tutor -------------------------------------------------------------------------------------------------------------
export type ClassMine = S['TutoringGroupClassMine'];
export type ClassCreate = S['TutoringGroupClassCreateRequest'];
export type ClassUpdate = S['TutoringGroupClassUpdateRequest'];
export type SectionMine = S['TutoringGroupSectionMine'];
export type SectionSummary = S['TutoringGroupSectionSummary'];
export type SectionCreate = S['TutoringGroupSectionCreateRequest'];
export type SectionUpdate = S['TutoringGroupSectionUpdateRequest'];
export type SessionMine = S['TutoringGroupSessionMine'];
export type RosterEntry = S['TutoringGroupRosterEntry'];
export type ClassStatus = NonNullable<ClassMine['status']>;
