import type { components } from "@school/api-client";

type S = components["schemas"];

// --- what families read ----------------------------------------------------------------------------------------------
export type GroupClassCard = S["TutoringGroupClassCard"];
export type GroupClassPage = S["TutoringGroupClassPage"];
export type GroupClass = S["TutoringGroupClass"];
export type WeeklyTime = S["TutoringGroupWeeklyTime"];
export type GroupTutor = S["TutoringGroupTutor"];
export type GroupEnrolment = S["TutoringGroupEnrolment"];
export type GroupEnrolmentPage = S["CursorPageTutoringGroupEnrolment"];
export type GroupEnrolmentHeld = S["TutoringGroupEnrolmentHeld"];
export type GroupEnrolmentCreate = S["TutoringGroupEnrolmentCreateRequest"];
export type GroupSession = S["TutoringGroupSession"];
export type GroupJoinTicket = S["TutoringJoinTicket"];

// --- the tutor's side --------------------------------------------------------------------------------------------------
export type ClassMine = S["TutoringGroupClassMine"];
export type ClassCreate = S["TutoringGroupClassCreateRequest"];
export type ClassUpdate = S["TutoringGroupClassUpdateRequest"];
export type SectionMine = S["TutoringGroupSectionMine"];
export type SectionSummary = S["TutoringGroupSectionSummary"];
export type SectionCreate = S["TutoringGroupSectionCreateRequest"];
export type SectionUpdate = S["TutoringGroupSectionUpdateRequest"];
export type SessionMine = S["TutoringGroupSessionMine"];
export type RosterEntry = S["TutoringGroupRosterEntry"];

// --- HOME group classes (M47d): requests for places, the area and the venue ---------------------------------------------------------
export type GroupPlace = S["TutoringGroupPlace"];
export type GroupPlacePage = S["CursorPageTutoringGroupPlace"];
export type PlaceRequested = S["TutoringGroupPlaceRequested"];
export type RosterPlace = S["TutoringGroupPlaceRosterEntry"];
export type GroupVenue = S["TutoringGroupVenue"];
export type GroupArea = S["TutoringGroupArea"];
export type PlaceReason = S["TutoringGroupPlaceReasonRequest"]["reasonCode"];
export type PlaceStatus = NonNullable<GroupPlace["status"]>;
export type DeliveryMode = "ONLINE" | "HOME";

// --- the console -------------------------------------------------------------------------------------------------------
export type PlatformSection = S["TutoringPlatformGroupSection"];
export type PlatformSectionPage = S["CursorPageTutoringPlatformGroupSection"];
export type PlatformEnrolment = S["TutoringPlatformGroupEnrolment"];
// M47c: disputes of held sessions and refunds after settlement
export type PlatformEnrolmentSession = S["TutoringPlatformGroupEnrolmentSession"];
export type PlatformGroupDispute = S["TutoringPlatformGroupDispute"];
export type PlatformGroupDisputePage = S["CursorPageTutoringPlatformGroupDispute"];
export type GroupDisputeOutcome = S["TutoringGroupDisputeDecisionRequest"]["outcome"];
export type GroupDisputeStatus = "OPEN" | "DECIDED";
export type SessionDisputeView = NonNullable<GroupSession["dispute"]>;
export type PlatformCancelReason = S["TutoringPlatformCancelRequest"]["reasonCode"];
export type FamilyCancelReason = S["TutoringFamilyCancelRequest"]["reasonCode"];
export type TutorCancelReason = S["TutoringTutorCancelRequest"]["reasonCode"];

export type AgeGroup = NonNullable<GroupClass["ageGroups"]>[number];
export type MediaFormat = NonNullable<GroupClass["mediaFormat"]>;
export type ClassStatus = NonNullable<ClassMine["status"]>;
export type SectionStatus = NonNullable<SectionSummary["status"]>;
export type EnrolmentStatus = NonNullable<GroupEnrolment["status"]>;
export type SessionStatus = NonNullable<GroupSession["status"]>;
export type AgeBand = NonNullable<RosterEntry["ageBand"]>;

/** The age groups of a class for children (D64: a class is for adults or for children, never both). */
export const CHILD_AGE_GROUPS = ["PRIMARY", "LOWER_SECONDARY", "UPPER_SECONDARY"] as const satisfies readonly AgeGroup[];
export const ADULT_AGE_GROUPS = ["ADULT"] as const satisfies readonly AgeGroup[];
export const CLASS_STATUSES: readonly ClassStatus[] = ["DRAFT", "PENDING_REVIEW", "PUBLISHED", "ARCHIVED"];
export const SECTION_STATUSES: readonly SectionStatus[] = ["DRAFT", "OPEN", "MIN_REACHED", "FULL", "RUNNING", "COMPLETED", "CANCELLED"];
export const ENROLMENT_STATUSES: readonly EnrolmentStatus[] = ["HELD", "EXPIRED", "CONFIRMED", "COMPLETED", "CANCELLED", "REFUNDED"];
export const PLACE_STATUSES: readonly PlaceStatus[] = ["REQUESTED", "ACCEPTED", "DECLINED", "CANCELLED", "COMPLETED"];
/** The reasons each side may give when a place is withdrawn, declined or removed (the API's closed lists, M47d). */
export const FAMILY_PLACE_REASONS = ["CHANGED_MIND", "SCHEDULE_CONFLICT", "FOUND_ANOTHER", "OTHER"] as const satisfies readonly PlaceReason[];
export const TUTOR_PLACE_REASONS = ["NOT_AVAILABLE", "NOT_A_FIT", "CLASS_FULL", "OTHER"] as const satisfies readonly PlaceReason[];
export const SESSION_STATUSES: readonly SessionStatus[] = ["SCHEDULED", "COMPLETED", "TUTOR_ABSENT", "CANCELLED"];
export const AGE_BANDS: readonly AgeBand[] = ["UNDER_6", "AGE_6_TO_9", "AGE_10_TO_12", "AGE_13_TO_15", "AGE_16_TO_17", "MINOR", "ADULT"];

/** The reasons each role may give when a weekly time or an enrolment is cancelled (the API's closed lists). */
export const GROUP_FAMILY_CANCEL_REASONS = ["SCHEDULE_CHANGE", "NO_LONGER_NEEDED", "LEARNER_UNWELL", "TECHNICAL_PROBLEM", "OTHER"] as const satisfies readonly FamilyCancelReason[];
export const GROUP_TUTOR_CANCEL_REASONS = ["TUTOR_UNAVAILABLE", "TECHNICAL_PROBLEM", "OTHER"] as const satisfies readonly TutorCancelReason[];
export const GROUP_PLATFORM_CANCEL_REASONS = ["SAFETY", "TUTOR_SUSPENDED", "PLATFORM_ERROR", "TECHNICAL_PROBLEM", "OTHER"] as const satisfies readonly PlatformCancelReason[];

/**
 * Compile-time proof that each list the screens offer is the **whole** enum of the API: a new code or status fails the build here
 * until the screens (and their words) have it.
 */
type Whole<Union extends string, List extends readonly string[]> = [Exclude<Union, List[number]>] extends [never] ? true : never;
export const _classStatusIsWhole: Whole<ClassStatus, typeof CLASS_STATUSES> = true;
export const _sectionStatusIsWhole: Whole<SectionStatus, typeof SECTION_STATUSES> = true;
export const _enrolmentStatusIsWhole: Whole<EnrolmentStatus, typeof ENROLMENT_STATUSES> = true;
export const _placeStatusIsWhole: Whole<PlaceStatus, typeof PLACE_STATUSES> = true;
export const _placeReasonIsWhole: Whole<PlaceReason, readonly [...typeof FAMILY_PLACE_REASONS, ...typeof TUTOR_PLACE_REASONS]> = true;
export const _sessionStatusIsWhole: Whole<SessionStatus, typeof SESSION_STATUSES> = true;
export const _ageBandIsWhole: Whole<AgeBand, typeof AGE_BANDS> = true;
export const _familyCancelIsWhole: Whole<FamilyCancelReason, typeof GROUP_FAMILY_CANCEL_REASONS> = true;
export const _tutorCancelIsWhole: Whole<TutorCancelReason, typeof GROUP_TUTOR_CANCEL_REASONS> = true;
export const _platformCancelIsWhole: Whole<PlatformCancelReason, typeof GROUP_PLATFORM_CANCEL_REASONS> = true;
export const _ageGroupIsWhole: Whole<AgeGroup, readonly [...typeof CHILD_AGE_GROUPS, ...typeof ADULT_AGE_GROUPS]> = true;
