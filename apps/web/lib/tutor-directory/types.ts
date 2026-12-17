import type { components } from "@school/api-client";

type S = components["schemas"];

export type DirectoryCapabilities = S["TutorDirectoryCapabilities"];
export type DirectorySearchResult = S["TutorSearchResult"];
export type DirectoryCard = S["TutorDirectoryCard"];
export type DirectoryProfile = S["TutorDirectoryProfile"];
export type DirectoryPreview = S["TutorDirectoryPreview"];
export type DirectorySubject = S["TutorDirectorySubject"];
export type SearchOrdering = S["TutorSearchOrdering"];
export type RateView = S["TutorRateView"];
export type AreaRef = S["TutorAreaRef"];
export type AreaOption = S["TutorAreaOption"];
export type LocationView = S["TutorLocationView"];
export type AvailabilityView = S["TutorAvailabilityView"];
export type CurriculumOptions = S["TutorCurriculumOptions"];
export type LevelOption = S["TutorCurriculumLevelOption"];
export type SettingsView = S["TutorDirectorySettingsView"];

export type RateUnit = NonNullable<RateView["unit"]>;
export type AgeGroup = NonNullable<SettingsView["ageGroups"]>[number];
export type DeliveryMode = "IN_PERSON" | "ONLINE";
export type OrderingFactor = NonNullable<SearchOrdering["factors"]>[number];
export type HiddenReason = NonNullable<DirectoryPreview["hiddenReasons"]>[number];

export const RATE_UNITS: readonly RateUnit[] = ["HOUR", "SESSION", "WEEK", "MONTH"];
export const AGE_GROUPS: readonly AgeGroup[] = ["PRIMARY", "LOWER_SECONDARY", "UPPER_SECONDARY", "ADULT"];
export const DELIVERY_MODES: readonly DeliveryMode[] = ["IN_PERSON", "ONLINE"];
export const ORDERING_FACTORS: readonly OrderingFactor[] = ["RELEVANCE", "RECENT_ACTIVITY", "DAILY_ROTATION"];
export const HIDDEN_REASONS: readonly HiddenReason[] = ["DIRECTORY_OFF", "NOT_VERIFIED", "SUSPENDED", "LISTING_NOT_APPROVED", "ACCOUNT_INACTIVE", "NO_SUBSCRIPTION", "SUBSCRIPTION_ENDED"];
/** ISO days: 1 is Monday. */
export const DAYS: readonly number[] = [1, 2, 3, 4, 5, 6, 7];
