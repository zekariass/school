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
/** Why a reviewer returned a class to its draft (D67; a code, never text). */
export type ClassReviewReason = NonNullable<ClassMine['reasonCode']>;
export const CLASS_REVIEW_REASONS = ['INCOMPLETE', 'UNREADABLE', 'NOT_ACCEPTED', 'IMAGE_NOT_ACCEPTED', 'OTHER'] as const satisfies readonly ClassReviewReason[];

// --- HOME group classes (M47d): requests for places, the area and the venue ------------------------------------------------------
export type GroupPlace = S['TutoringGroupPlace'];
export type GroupPlacePage = S['CursorPageTutoringGroupPlace'];
export type PlaceCreate = S['TutoringGroupPlaceCreateRequest'];
export type PlaceRequested = S['TutoringGroupPlaceRequested'];
export type RosterPlace = S['TutoringGroupPlaceRosterEntry'];
export type PlaceSession = S['TutoringGroupPlaceSession'];
export type GroupVenue = S['TutoringGroupVenue'];
export type GroupArea = S['TutoringGroupArea'];
export type PlaceReason = S['TutoringGroupPlaceReasonRequest']['reasonCode'];
export type PlaceStatus = NonNullable<GroupPlace['status']>;
export type DeliveryMode = 'ONLINE' | 'HOME';

export const PLACE_STATUSES = ['REQUESTED', 'ACCEPTED', 'DECLINED', 'CANCELLED', 'COMPLETED'] as const satisfies readonly PlaceStatus[];
/** The reasons each side may give when a place is withdrawn, declined or removed (the API's closed lists). */
export const FAMILY_PLACE_REASONS = ['CHANGED_MIND', 'SCHEDULE_CONFLICT', 'FOUND_ANOTHER', 'OTHER'] as const satisfies readonly PlaceReason[];
export const TUTOR_PLACE_REASONS = ['NOT_AVAILABLE', 'NOT_A_FIT', 'CLASS_FULL', 'OTHER'] as const satisfies readonly PlaceReason[];

/** Compile-time proof that a list is the whole union: a new code of the API fails `typecheck` until the screens have words for it. */
type Whole<Union extends string, List extends readonly string[]> = [Exclude<Union, List[number]>] extends [never] ? true : never;
export const _placeStatusIsWhole: Whole<PlaceStatus, typeof PLACE_STATUSES> = true;
export const _classReviewReasonIsWhole: Whole<ClassReviewReason, typeof CLASS_REVIEW_REASONS> = true;
export const _placeReasonIsWhole: Whole<PlaceReason, readonly [...typeof FAMILY_PLACE_REASONS, ...typeof TUTOR_PLACE_REASONS]> = true;
