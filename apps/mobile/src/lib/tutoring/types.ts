import type { components } from '@school/api-client';

type S = components['schemas'];

// --- families ----------------------------------------------------------------------------------------------------------
export type Learner = S['TutoringLearner'];
export type LearnerKind = NonNullable<Learner['kind']>;
export type LearnerCreate = S['TutoringLearnerCreateRequest'];
export type LearnerUpdate = S['TutoringLearnerUpdateRequest'];
export type SavedPage = S['CursorPageTutorDirectoryCard'];
export type BookableSlots = S['TutorBookableSlots'];
export type BookableSlot = S['TutorBookableSlot'];

// --- the tutor's own side ----------------------------------------------------------------------------------------------
export type TutorCapabilities = S['TutorCapabilities'];
export type OwnProfile = S['TutorProfileView'];
export type ServicesView = S['TutorServicesView'];
export type ServiceView = S['TutorServiceView'];
export type ServiceCreate = S['TutorServiceCreateRequest'];
export type ServiceUpdate = S['TutorServiceUpdateRequest'];
export type PriceFloor = S['TutorPriceFloorView'];
export type TimeOffList = S['TutorTimeOffList'];
export type TimeOff = S['TutorTimeOffView'];
export type TimeOffRequest = S['TutorTimeOffRequest'];
export type PriceBelowFloorProblem = S['TutoringPriceBelowFloorProblem'];
