import type { AgeGroup, OrderingFactor, RateUnit } from './types';

export const AGE_LABEL = {
  PRIMARY: 'tutorDirectory.age.PRIMARY',
  LOWER_SECONDARY: 'tutorDirectory.age.LOWER_SECONDARY',
  UPPER_SECONDARY: 'tutorDirectory.age.UPPER_SECONDARY',
  ADULT: 'tutorDirectory.age.ADULT',
} as const satisfies Record<AgeGroup, string>;

/** The informational rate of a listing without services ("From … per hour"): shown on a card only when it has no starting price. */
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

export const PROFICIENCY_LABEL = {
  CONVERSATIONAL: 'tutors.proficiency.CONVERSATIONAL',
  FLUENT: 'tutors.proficiency.FLUENT',
  NATIVE: 'tutors.proficiency.NATIVE',
} as const;
