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

export type RateUnit = NonNullable<RateView['unit']>;
export type AgeGroup = NonNullable<S['TutorDirectorySettingsView']['ageGroups']>[number];
export type DeliveryMode = 'IN_PERSON' | 'ONLINE';
export type OrderingFactor = NonNullable<SearchOrdering['factors']>[number];
