import type { components } from "@school/api-client";

type S = components["schemas"];

// --- families -------------------------------------------------------------------------------------------------------
export type Learner = S["TutoringLearner"];
export type LearnerKind = NonNullable<Learner["kind"]>;
export type LearnerCreate = S["TutoringLearnerCreateRequest"];
export type LearnerUpdate = S["TutoringLearnerUpdateRequest"];
export type SavedPage = S["CursorPageTutorDirectoryCard"];
export type BookableSlots = S["TutorBookableSlots"];
export type BookableSlot = S["TutorBookableSlot"];
export type PriceView = S["TutorServicePriceView"];
export type ProfileService = S["TutorDirectoryService"];
export type CardService = S["TutorDirectoryCardService"];
export type Qualification = S["TutorDirectoryQualification"];

export type DeliveryChoice = NonNullable<ProfileService["deliveryMode"]>;
export type MediaFormat = NonNullable<ProfileService["mediaFormat"]>;
export type TeachingType = NonNullable<ProfileService["teachingType"]>;
export type QualificationType = NonNullable<Qualification["type"]>;

export const DELIVERY_CHOICES: readonly DeliveryChoice[] = ["ONLINE", "HOME"];
export const MEDIA_FORMATS: readonly MediaFormat[] = ["VIDEO", "AUDIO"];
export const TEACHING_TYPES: readonly TeachingType[] = ["INDIVIDUAL", "GROUP"];
export const QUALIFICATION_TYPES: readonly QualificationType[] = ["DEGREE", "DIPLOMA", "CERTIFICATE", "TEACHING_LICENSE", "EXPERIENCE"];

// --- the tutor's own side -------------------------------------------------------------------------------------------
export type ServicesView = S["TutorServicesView"];
export type ServiceView = S["TutorServiceView"];
export type ServiceCreate = S["TutorServiceCreateRequest"];
export type ServiceUpdate = S["TutorServiceUpdateRequest"];
export type PriceFloor = S["TutorPriceFloorView"];
export type TimeOffList = S["TutorTimeOffList"];
export type TimeOff = S["TutorTimeOffView"];
export type TimeOffRequest = S["TutorTimeOffRequest"];
