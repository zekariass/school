/**
 * Pure rules of the tutor's service form (M44). A service is one delivery mode (ONLINE with a media format, or HOME with the tutor's
 * own places) with its subjects, prices per lesson length and booking rules. The limits mirror the API's (the API checks everything
 * again and its problem is shown as it is); the price floor is shown beforehand from `GET /tutors/me/services` so a tutor is not
 * surprised, but only the API refuses a price. Amounts are whole minor units of the currency the API names; the number of decimals
 * is passed in (`currencyDigits`). The same rules as the web's `lib/tutoring/service-form.ts`.
 */
import { ApiRequestError } from '@/lib/api-error';
import { minorToDecimalText } from '@/lib/fees/money';
import { parseAmount } from '@/lib/tutor-directory/model';
import type { AgeGroup, DeliveryChoice, MediaFormat } from '@/lib/tutor-directory/types';

import type { PriceFloor, PriceBelowFloorProblem, ServiceCreate, ServiceUpdate, ServiceView, ServicesView } from './types';

export const SERVICE_LIMITS = {
  description: 1000,
  travel: 200,
  subjects: 20,
  places: 5,
  notice: { min: 0, max: 720 },
  horizon: { min: 1, max: 180 },
  buffer: { min: 0, max: 120 },
} as const;

/** One row per lesson length the platform allows; an empty amount means "I don't offer this length". */
export interface PriceDraft {
  duration: number;
  amount: string;
}

export interface ServiceDraft {
  deliveryMode: DeliveryChoice;
  mediaFormat: MediaFormat;
  description: string;
  travelDescription: string;
  subjectIds: string[];
  locationIds: string[];
  ageGroups: AgeGroup[];
  prices: PriceDraft[];
  minNoticeHours: string;
  bookingHorizonDays: string;
  bufferMinutes: string;
}

export function newDraft(deliveryMode: DeliveryChoice, durations: readonly number[] | undefined): ServiceDraft {
  return {
    deliveryMode,
    mediaFormat: 'VIDEO',
    description: '',
    travelDescription: '',
    subjectIds: [],
    locationIds: [],
    ageGroups: [],
    prices: (durations ?? []).map((duration) => ({ duration, amount: '' })),
    minNoticeHours: '',
    bookingHorizonDays: '',
    bufferMinutes: '',
  };
}

/** An existing service as a draft; lengths the platform allows and the service has no price for stay as empty rows. */
export function draftOf(service: ServiceView, durations: readonly number[] | undefined, currency: string | undefined, digits: number): ServiceDraft {
  const byLength = new Map((service.prices ?? []).map((price) => [price.durationMinutes ?? 0, price.priceMinor ?? 0]));
  const lengths = [...new Set([...(durations ?? []), ...byLength.keys()])].sort((a, b) => a - b);
  return {
    deliveryMode: service.deliveryMode ?? 'ONLINE',
    mediaFormat: service.mediaFormat ?? 'VIDEO',
    description: service.description ?? '',
    travelDescription: service.travelDescription ?? '',
    subjectIds: (service.subjects ?? []).flatMap((subject) => (subject.id ? [subject.id] : [])),
    locationIds: (service.locations ?? []).flatMap((location) => (location.id ? [location.id] : [])),
    ageGroups: [...(service.ageGroups ?? [])],
    prices: lengths.map((duration) => {
      const minor = byLength.get(duration);
      return { duration, amount: minor === undefined ? '' : currency ? minorToDecimalText(minor, currency, { [currency]: digits }) : String(minor) };
    }),
    minNoticeHours: service.minNoticeHours !== undefined ? String(service.minNoticeHours) : '',
    bookingHorizonDays: service.bookingHorizonDays !== undefined ? String(service.bookingHorizonDays) : '',
    bufferMinutes: service.bufferMinutes !== undefined ? String(service.bufferMinutes) : '',
  };
}

export type ServiceProblem =
  | 'subjectsRequired'
  | 'subjectsMany'
  | 'placesRequired'
  | 'placesMany'
  | 'pricesRequired'
  | 'descriptionLong'
  | 'travelLong'
  | 'noticeInvalid'
  | 'horizonInvalid'
  | 'bufferInvalid';

export interface ServiceProblems {
  form: ServiceProblem[];
  /** The rows whose amount is not an amount, by length. */
  priceInvalid: number[];
  /** The rows below the floor the API announced, by length (the API refuses them too). */
  belowFloor: number[];
}

const whole = (text: string, min: number, max: number): boolean => text.trim() === '' || (/^\d+$/.test(text.trim()) && Number(text) >= min && Number(text) <= max);

export function floorFor(floors: readonly PriceFloor[] | undefined, media: MediaFormat, duration: number): number | undefined {
  return (floors ?? []).find((floor) => floor.mediaFormat === media && floor.durationMinutes === duration)?.floorMinor;
}

export function serviceProblems(draft: ServiceDraft, digits: number, floors: readonly PriceFloor[] | undefined): ServiceProblems {
  const form: ServiceProblem[] = [];
  if (draft.subjectIds.length === 0) form.push('subjectsRequired');
  if (draft.subjectIds.length > SERVICE_LIMITS.subjects) form.push('subjectsMany');
  if (draft.deliveryMode === 'HOME') {
    if (draft.locationIds.length === 0) form.push('placesRequired');
    if (draft.locationIds.length > SERVICE_LIMITS.places) form.push('placesMany');
  }
  if ([...draft.description.trim()].length > SERVICE_LIMITS.description) form.push('descriptionLong');
  if ([...draft.travelDescription.trim()].length > SERVICE_LIMITS.travel) form.push('travelLong');
  if (!whole(draft.minNoticeHours, SERVICE_LIMITS.notice.min, SERVICE_LIMITS.notice.max)) form.push('noticeInvalid');
  if (!whole(draft.bookingHorizonDays, SERVICE_LIMITS.horizon.min, SERVICE_LIMITS.horizon.max)) form.push('horizonInvalid');
  if (!whole(draft.bufferMinutes, SERVICE_LIMITS.buffer.min, SERVICE_LIMITS.buffer.max)) form.push('bufferInvalid');

  const priceInvalid: number[] = [];
  const belowFloor: number[] = [];
  let offered = 0;
  for (const row of draft.prices) {
    if (row.amount.trim() === '') continue;
    offered += 1;
    const minor = parseAmount(row.amount, digits);
    if (minor === null) {
      priceInvalid.push(row.duration);
      continue;
    }
    const floor = draft.deliveryMode === 'ONLINE' ? floorFor(floors, draft.mediaFormat, row.duration) : undefined;
    if (floor !== undefined && minor < floor) belowFloor.push(row.duration);
  }
  if (offered === 0) form.push('pricesRequired');
  return { form, priceInvalid, belowFloor };
}

export const isValid = (problems: ServiceProblems): boolean => problems.form.length === 0 && problems.priceInvalid.length === 0 && problems.belowFloor.length === 0;

function priceBody(draft: ServiceDraft, digits: number): { durationMinutes: number; priceMinor: number }[] {
  return draft.prices.flatMap((row) => {
    const minor = row.amount.trim() === '' ? null : parseAmount(row.amount, digits);
    return minor === null ? [] : [{ durationMinutes: row.duration, priceMinor: minor }];
  });
}

const optionalNumber = (text: string): number | undefined => (text.trim() === '' ? undefined : Number(text));

/** The body that offers a new service. A field left empty is not sent, so the API's default applies. */
export function createBody(draft: ServiceDraft, digits: number): ServiceCreate {
  const description = draft.description.trim();
  const travel = draft.travelDescription.trim();
  const notice = optionalNumber(draft.minNoticeHours);
  const horizon = optionalNumber(draft.bookingHorizonDays);
  const buffer = optionalNumber(draft.bufferMinutes);
  return {
    deliveryMode: draft.deliveryMode,
    ...(draft.deliveryMode === 'ONLINE' ? { mediaFormat: draft.mediaFormat } : {}),
    ...(description ? { description } : {}),
    subjectIds: draft.subjectIds,
    ...(draft.ageGroups.length > 0 ? { ageGroups: draft.ageGroups } : {}),
    ...(notice !== undefined ? { minNoticeHours: notice } : {}),
    ...(horizon !== undefined ? { bookingHorizonDays: horizon } : {}),
    ...(buffer !== undefined ? { bufferMinutes: buffer } : {}),
    ...(draft.deliveryMode === 'HOME' ? { locationIds: draft.locationIds, ...(travel ? { travelDescription: travel } : {}) } : {}),
    prices: priceBody(draft, digits),
  };
}

const sameSet = (a: readonly string[], b: readonly string[]) => a.length === b.length && [...a].sort().join() === [...b].sort().join();

/** The change of an edit: only what differs from the saved service (lists replace the whole list, a cleared text is `clear…`). Null when nothing changed. */
export function updateBody(draft: ServiceDraft, saved: ServiceView, currency: string | undefined, digits: number): ServiceUpdate | null {
  const before = draftOf(saved, draft.prices.map((row) => row.duration), currency, digits);
  const body: ServiceUpdate = {};
  const description = draft.description.trim();
  if (description !== before.description.trim()) {
    if (description) body.description = description;
    else body.clearDescription = true;
  }
  if (draft.deliveryMode === 'HOME') {
    const travel = draft.travelDescription.trim();
    if (travel !== before.travelDescription.trim()) {
      if (travel) body.travelDescription = travel;
      else body.clearTravelDescription = true;
    }
    if (!sameSet(draft.locationIds, before.locationIds)) body.locationIds = draft.locationIds;
  }
  if (!sameSet(draft.subjectIds, before.subjectIds)) body.subjectIds = draft.subjectIds;
  if (!sameSet(draft.ageGroups, before.ageGroups)) {
    if (draft.ageGroups.length > 0) body.ageGroups = draft.ageGroups;
    else body.clearAgeGroups = true;
  }
  const notice = optionalNumber(draft.minNoticeHours);
  const horizon = optionalNumber(draft.bookingHorizonDays);
  const buffer = optionalNumber(draft.bufferMinutes);
  if (notice !== undefined && notice !== saved.minNoticeHours) body.minNoticeHours = notice;
  if (horizon !== undefined && horizon !== saved.bookingHorizonDays) body.bookingHorizonDays = horizon;
  if (buffer !== undefined && buffer !== saved.bufferMinutes) body.bufferMinutes = buffer;
  const prices = priceBody(draft, digits);
  const was = priceBody(before, digits);
  if (JSON.stringify(prices) !== JSON.stringify(was)) body.prices = prices;
  return Object.keys(body).length > 0 ? body : null;
}

// --- what the tutor sees about the whole page --------------------------------------------------------------------------

/** The four switches of the services page, in a fixed order (the group ones arrive with group classes). */
export const SERVICE_SWITCHES = [
  { key: 'INDIVIDUAL_ONLINE', teaching: 'INDIVIDUAL', mode: 'ONLINE' },
  { key: 'INDIVIDUAL_HOME', teaching: 'INDIVIDUAL', mode: 'HOME' },
  { key: 'GROUP_ONLINE', teaching: 'GROUP', mode: 'ONLINE' },
  { key: 'GROUP_HOME', teaching: 'GROUP', mode: 'HOME' },
] as const;
export type SwitchKey = (typeof SERVICE_SWITCHES)[number]['key'];

/** The tutor's service of a delivery mode, if there is one. */
export const serviceOf = (view: ServicesView | undefined, mode: DeliveryChoice): ServiceView | undefined => (view?.services ?? []).find((service) => service.deliveryMode === mode);

/** Home lessons are offered only while the platform has them open (the API decides all the same: 403 `tutoring.home_disabled`). */
export const homeAvailable = (view: ServicesView | undefined): boolean => view?.homeEnabled === true;

/** Whether a switch can be turned on: only the individual ones, and home only where it is open and the tutor has a place to teach at. */
export function switchAvailable(key: SwitchKey, view: ServicesView | undefined, placeCount: number): boolean {
  if (key === 'INDIVIDUAL_ONLINE') return true;
  if (key === 'INDIVIDUAL_HOME') return homeAvailable(view) && placeCount > 0;
  return false;
}

// --- the price problems ------------------------------------------------------------------------------------------------

export interface PriceProblem {
  code: 'tutoring.price_below_floor' | 'tutoring.fx_rate_missing';
  floorMinor?: number;
  durationMinutes?: number;
  currencyCode?: string;
}

/**
 * The API's two price refusals with the amounts it announced (the generated `TutoringPriceBelowFloorProblem` members), or null for
 * any other error. The API's other refusals here (`tutoring.price_floor_unreachable`, `tutor.age_groups_invalid`,
 * `tutoring.manage_required`) are shown through `problem.detail`.
 */
export function priceProblemOf(error: unknown): PriceProblem | null {
  if (!(error instanceof ApiRequestError) || !error.problem) return null;
  const problem: PriceBelowFloorProblem = error.problem;
  const code = problem.code;
  if (code !== 'tutoring.price_below_floor' && code !== 'tutoring.fx_rate_missing') return null;
  const floor = typeof problem.floorMinor === 'number' ? problem.floorMinor : undefined;
  const duration = typeof problem.durationMinutes === 'number' ? problem.durationMinutes : undefined;
  const currency = typeof problem.currencyCode === 'string' ? problem.currencyCode : undefined;
  return {
    code,
    ...(floor !== undefined ? { floorMinor: floor } : {}),
    ...(duration !== undefined ? { durationMinutes: duration } : {}),
    ...(currency !== undefined ? { currencyCode: currency } : {}),
  };
}

// --- time off ----------------------------------------------------------------------------------------------------------

export interface TimeOffDraft {
  startsOn: string;
  endsOn: string;
  /** Both empty (whole days) or both set (one day's hours). */
  startTime: string;
  endTime: string;
}

export type TimeOffProblem = 'endBeforeStart' | 'pastDate' | 'tooLong' | 'windowOneDay' | 'windowBoth' | 'windowOrder';

/** `today` is a civil date in the tutor's zone (passed in). A range is at most a year, a time window needs one day and both times. */
export function timeOffProblem(draft: TimeOffDraft, today: string): TimeOffProblem | null {
  if (draft.endsOn < draft.startsOn) return 'endBeforeStart';
  if (draft.endsOn < today) return 'pastDate';
  const days = (Date.parse(`${draft.endsOn}T00:00:00Z`) - Date.parse(`${draft.startsOn}T00:00:00Z`)) / 86_400_000;
  if (days > 366) return 'tooLong';
  const hasStart = draft.startTime !== '';
  const hasEnd = draft.endTime !== '';
  if (hasStart !== hasEnd) return 'windowBoth';
  if (hasStart && draft.startsOn !== draft.endsOn) return 'windowOneDay';
  if (hasStart && draft.endTime <= draft.startTime) return 'windowOrder';
  return null;
}

export function timeOffBody(draft: TimeOffDraft) {
  return {
    startsOn: draft.startsOn,
    endsOn: draft.endsOn,
    ...(draft.startTime ? { startTime: draft.startTime, endTime: draft.endTime } : {}),
  };
}
