import type { BookingBlock, ServiceKind } from './lessons';
import type { LearnerProblem } from './learners';
import type { ServiceProblem, TimeOffProblem } from './service-form';
import type { AgeGroup, DeliveryChoice, MediaFormat, QualificationType, TeachingType } from '@/lib/tutor-directory/types';

/** Catalog keys by enum value (checked against the catalogs by `catalog.test.ts`). */

export const KIND_LABEL = {
  ONLINE_VIDEO: 'mobile.tutoring.kind.ONLINE_VIDEO',
  ONLINE_AUDIO: 'mobile.tutoring.kind.ONLINE_AUDIO',
  HOME: 'mobile.tutoring.kind.HOME',
} as const satisfies Record<ServiceKind, string>;

export const DELIVERY_LABEL = {
  ONLINE: 'mobile.tutoring.filters.deliveryOnline',
  HOME: 'mobile.tutoring.filters.deliveryHome',
} as const satisfies Record<DeliveryChoice, string>;

export const TEACHING_LABEL = {
  INDIVIDUAL: 'mobile.tutoring.filters.teachingIndividual',
  GROUP: 'mobile.tutoring.filters.teachingGroup',
} as const satisfies Record<TeachingType, string>;

export const MEDIA_LABEL = {
  VIDEO: 'mobile.tutoring.filters.classroomVideo',
  AUDIO: 'mobile.tutoring.filters.classroomAudio',
} as const satisfies Record<MediaFormat, string>;

export const AGE_GROUPS: readonly AgeGroup[] = ['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT'];

export const QUALIFICATION_LABEL = {
  DEGREE: 'mobile.tutoring.profile.qualification.DEGREE',
  DIPLOMA: 'mobile.tutoring.profile.qualification.DIPLOMA',
  CERTIFICATE: 'mobile.tutoring.profile.qualification.CERTIFICATE',
  TEACHING_LICENSE: 'mobile.tutoring.profile.qualification.TEACHING_LICENSE',
  EXPERIENCE: 'mobile.tutoring.profile.qualification.EXPERIENCE',
} as const satisfies Record<QualificationType, string>;

export const FILTER_PROBLEM_LABEL = {
  queryShort: 'tutorDirectory.filters.problem.queryShort',
  queryLong: 'tutorDirectory.filters.problem.queryLong',
  priceInvalid: 'mobile.tutoring.filters.problem.priceInvalid',
  priceOrder: 'mobile.tutoring.filters.problem.priceOrder',
  timeBoth: 'mobile.tutoring.filters.problem.timeBoth',
  timeOrder: 'mobile.tutoring.filters.problem.timeOrder',
} as const;

export const LEARNER_PROBLEM_LABEL = {
  nameRequired: 'mobile.tutoring.children.problem.nameRequired',
  nameLong: 'mobile.tutoring.children.problem.nameLong',
  monthInvalid: 'mobile.tutoring.children.problem.monthInvalid',
  yearInvalid: 'mobile.tutoring.children.problem.yearInvalid',
  future: 'mobile.tutoring.children.problem.future',
} as const satisfies Record<LearnerProblem, string>;

export const SERVICE_PROBLEM_LABEL = {
  subjectsRequired: 'mobile.tutorServices.problem.subjectsRequired',
  subjectsMany: 'mobile.tutorServices.problem.subjectsMany',
  placesRequired: 'mobile.tutorServices.problem.placesRequired',
  placesMany: 'mobile.tutorServices.problem.placesMany',
  pricesRequired: 'mobile.tutorServices.problem.pricesRequired',
  descriptionLong: 'mobile.tutorServices.problem.descriptionLong',
  travelLong: 'mobile.tutorServices.problem.travelLong',
  noticeInvalid: 'mobile.tutorServices.problem.noticeInvalid',
  horizonInvalid: 'mobile.tutorServices.problem.horizonInvalid',
  bufferInvalid: 'mobile.tutorServices.problem.bufferInvalid',
} as const satisfies Record<ServiceProblem, string>;

export const TIME_OFF_PROBLEM_LABEL = {
  endBeforeStart: 'mobile.tutorServices.timeOff.problem.endBeforeStart',
  pastDate: 'mobile.tutorServices.timeOff.problem.pastDate',
  tooLong: 'mobile.tutorServices.timeOff.problem.tooLong',
  windowOneDay: 'mobile.tutorServices.timeOff.problem.windowOneDay',
  windowBoth: 'mobile.tutorServices.timeOff.problem.windowBoth',
  windowOrder: 'mobile.tutorServices.timeOff.problem.windowOrder',
} as const satisfies Record<TimeOffProblem, string>;

/** Why Continue is off: the API's reason when it names one, else the general sentence (none when the service can be booked). */
export const BLOCK_LABEL = {
  cannotBook: 'mobile.tutoring.book.cannotBook',
  MARKETPLACE_OFF: 'mobile.tutoring.book.reason.MARKETPLACE_OFF',
  MINORS_REQUIREMENTS_MISSING: 'mobile.tutoring.book.reason.MINORS_REQUIREMENTS_MISSING',
  SERVICE_PAUSED: 'mobile.tutoring.book.reason.SERVICE_PAUSED',
  PAYMENTS_OFF: 'mobile.tutoring.book.reason.PAYMENTS_OFF',
} as const satisfies Record<BookingBlock, string>;

/** The parts of a day the booking sheet lists times under. */
export const PART_LABEL = {
  MORNING: 'mobile.tutoring.book.part.MORNING',
  AFTERNOON: 'mobile.tutoring.book.part.AFTERNOON',
  EVENING: 'mobile.tutoring.book.part.EVENING',
} as const;
