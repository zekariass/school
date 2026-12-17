import type { components } from '@school/api-client';

type S = components['schemas'];

export type DirectoryCapabilities = S['TutorDirectoryCapabilities'];
export type SearchResult = S['TutorSearchResult'];
export type DirectoryCard = S['TutorDirectoryCard'];
export type DirectoryProfile = S['TutorDirectoryProfile'];
export type SearchOrdering = S['TutorSearchOrdering'];
export type RateView = S['TutorRateView'];
export type LocationView = S['TutorLocationView'];
export type CurriculumOptions = S['TutorCurriculumOptions'];
export type ProfileService = S['TutorDirectoryService'];
export type CardService = S['TutorDirectoryCardService'];
export type PriceView = S['TutorServicePriceView'];
export type Qualification = S['TutorDirectoryQualification'];

export type RateUnit = NonNullable<RateView['unit']>;
export type AgeGroup = NonNullable<S['TutorDirectorySettingsView']['ageGroups']>[number];
/** ONLINE (the platform's classroom) or HOME (at the learner's home). */
export type DeliveryChoice = NonNullable<ProfileService['deliveryMode']>;
export type MediaFormat = NonNullable<ProfileService['mediaFormat']>;
export type TeachingType = NonNullable<ProfileService['teachingType']>;
export type OrderingFactor = NonNullable<SearchOrdering['factors']>[number];
export type QualificationType = NonNullable<Qualification['type']>;
