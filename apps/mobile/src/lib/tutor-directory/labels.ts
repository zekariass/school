import type { AgeGroup, DeliveryMode, OrderingFactor, RateUnit } from './types';

export const MODE_LABEL = {
  IN_PERSON: 'tutorDirectory.mode.IN_PERSON',
  ONLINE: 'tutorDirectory.mode.ONLINE',
} as const satisfies Record<DeliveryMode, string>;

export const AGE_LABEL = {
  PRIMARY: 'tutorDirectory.age.PRIMARY',
  LOWER_SECONDARY: 'tutorDirectory.age.LOWER_SECONDARY',
  UPPER_SECONDARY: 'tutorDirectory.age.UPPER_SECONDARY',
  ADULT: 'tutorDirectory.age.ADULT',
} as const satisfies Record<AgeGroup, string>;

export const UNIT_LABEL = {
  HOUR: 'tutorDirectory.rate.unit.HOUR',
  SESSION: 'tutorDirectory.rate.unit.SESSION',
  WEEK: 'tutorDirectory.rate.unit.WEEK',
  MONTH: 'tutorDirectory.rate.unit.MONTH',
} as const satisfies Record<RateUnit, string>;

export const RATE_FROM_LABEL = {
  HOUR: 'tutorDirectory.rate.from.HOUR',
  SESSION: 'tutorDirectory.rate.from.SESSION',
  WEEK: 'tutorDirectory.rate.from.WEEK',
  MONTH: 'tutorDirectory.rate.from.MONTH',
} as const satisfies Record<RateUnit, string>;

export const FACTOR_LABEL = {
  RELEVANCE: 'tutorDirectory.ordering.factor.RELEVANCE',
  RECENT_ACTIVITY: 'tutorDirectory.ordering.factor.RECENT_ACTIVITY',
  DAILY_ROTATION: 'tutorDirectory.ordering.factor.DAILY_ROTATION',
} as const satisfies Record<OrderingFactor, string>;

export const PROBLEM_LABEL = {
  queryShort: 'tutorDirectory.filters.problem.queryShort',
  queryLong: 'tutorDirectory.filters.problem.queryLong',
  rateInvalid: 'tutorDirectory.filters.problem.rateInvalid',
  rateOrder: 'tutorDirectory.filters.problem.rateOrder',
} as const;

export const PROFICIENCY_LABEL = {
  CONVERSATIONAL: 'tutors.proficiency.CONVERSATIONAL',
  FLUENT: 'tutors.proficiency.FLUENT',
  NATIVE: 'tutors.proficiency.NATIVE',
} as const;
