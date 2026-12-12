/**
 * Pure rules of HOME group classes on the phone (M47d, decision D66): a class taught at a physical place, with **no money through the
 * platform**. A family **requests a place**, the tutor accepts or declines, and only an accepted place is a seat. What the screens may
 * do follows what the API sends (a place's `capabilities` and `status`, a weekly time's `venueGiven`, the class's `deliveryMode`);
 * nothing here is policy and nothing here touches a venue (it is read only on demand, `lib/groups/venue.ts`), a route's content, storage
 * or React. Amounts are never computed: the informative price is the API's minor unit, shown only as "paid directly to the tutor".
 */
import { ApiRequestError } from '@/lib/api-error';

import {
  FAMILY_PLACE_REASONS,
  PLACE_STATUSES,
  TUTOR_PLACE_REASONS,
  type ClassMine,
  type GroupArea,
  type GroupPlace,
  type PlaceReason,
  type PlaceStatus,
  type RosterPlace,
} from './types';

const hasProblemCode = (error: unknown, code: string): boolean => error instanceof ApiRequestError && error.problem?.code === code;

/** A class without a delivery mode (an answer from before M47d) is an online one. */
export const isHomeClass = (mode: string | undefined): boolean => mode === 'HOME';

/** The class's delivery for a draft or a card: a class made before M47d, or one that says nothing, is online. */
export const deliveryOf = (mine: Pick<ClassMine, 'deliveryMode'>): 'ONLINE' | 'HOME' => (mine.deliveryMode === 'HOME' ? 'HOME' : 'ONLINE');

/** Home tutorials are off (or the caller may not use them): the list of places says nothing instead of failing the page of group classes. */
export const placesAreOff = (error: unknown): boolean => error instanceof ApiRequestError && (error.status === 403 || error.status === 404);

/** The route of a place: its id only (never a name, a time or the venue). */
export const placeParams = (placeId: string): { placeId: string } => ({ placeId });

export const knownPlaceStatus = (status: string | undefined): PlaceStatus => (PLACE_STATUSES.includes(status as PlaceStatus) ? (status as PlaceStatus) : 'REQUESTED');

export type PlaceTone = 'good' | 'bad' | 'neutral';

export function placeTone(status: PlaceStatus | undefined): PlaceTone {
  switch (status) {
    case 'ACCEPTED':
    case 'COMPLETED':
      return 'good';
    case 'DECLINED':
    case 'CANCELLED':
      return 'bad';
    default:
      return 'neutral';
  }
}

/** The reasons each side may give (the API's closed lists). */
export const familyReasons = (): readonly PlaceReason[] => FAMILY_PLACE_REASONS;
export const tutorReasons = (): readonly PlaceReason[] => TUTOR_PLACE_REASONS;

/** The words' key of a closure's reason: a code the app knows, EXPIRED for a request nobody answered, else "the class time ended or changed". */
export function knownPlaceReason(code: string | undefined): PlaceReason | 'EXPIRED' | 'SYSTEM' {
  if (code && ([...FAMILY_PLACE_REASONS, ...TUTOR_PLACE_REASONS] as readonly string[]).includes(code)) return code as PlaceReason;
  return code === 'EXPIRED' ? 'EXPIRED' : 'SYSTEM';
}

/** Who ended a place, as the words know it. */
export type ClosedBy = 'FAMILY' | 'TUTOR' | 'PLATFORM' | 'SYSTEM';
export const knownClosedBy = (role: string | undefined): ClosedBy | null => (role === 'FAMILY' || role === 'TUTOR' || role === 'PLATFORM' || role === 'SYSTEM' ? role : null);

// --- a request for a place ----------------------------------------------------------------------------------------------------------

/** What went wrong with a request for a place, as the screen needs to tell it (the sentence itself is the API's). */
export type PlaceProblem = 'sectionFull' | 'closed' | 'alreadyRequested' | 'learnerBusy' | 'notEligible' | 'homeDisabled' | 'gone' | 'expired' | 'rateLimited' | 'other';

export function placeProblemOf(error: unknown): PlaceProblem {
  if (!(error instanceof ApiRequestError)) return 'other';
  if (error.status === 429) return 'rateLimited';
  if (hasProblemCode(error, 'tutoring.section_full')) return 'sectionFull';
  if (hasProblemCode(error, 'tutoring.enrolment_closed')) return 'closed';
  if (hasProblemCode(error, 'tutoring.already_enrolled')) return 'alreadyRequested';
  if (hasProblemCode(error, 'tutoring.learner_busy')) return 'learnerBusy';
  if (hasProblemCode(error, 'tutoring.learner_not_eligible') || hasProblemCode(error, 'tutoring.learner_unavailable')) return 'notEligible';
  if (hasProblemCode(error, 'tutoring.home_disabled') || hasProblemCode(error, 'tutoring.group_classes_disabled')) return 'homeDisabled';
  if (hasProblemCode(error, 'tutoring.group_place_expired')) return 'expired';
  if (error.status === 404) return 'gone';
  return 'other';
}

/** A problem after which the screen sends the family back to the weekly times (read again). */
export const placeSendsBackToTimes = (problem: PlaceProblem): boolean => problem === 'sectionFull' || problem === 'closed' || problem === 'gone';

/** The state the request screen is in after the last answer. */
export type RequestState = 'form' | 'sent' | 'times';

export function requestStateAfter(result: { ok: true } | { ok: false; error: unknown }): RequestState {
  if (result.ok) return 'sent';
  return placeSendsBackToTimes(placeProblemOf(result.error)) ? 'times' : 'form';
}

/** The body of the request: ids only (no name, no area, no time). */
export const placeBody = (input: { learnerId: string; sectionId: string }): { learnerId: string; sectionId: string } => ({ learnerId: input.learnerId, sectionId: input.sectionId });

/** Whether the request can be sent now: a learner chosen, the weekly time still offered with a place left, nothing in flight. */
export function canRequest(input: { learnerId: string; timeOffered: boolean; full: boolean; pending: boolean; sent: boolean }): boolean {
  return input.learnerId !== '' && input.timeOffered && !input.full && !input.pending && !input.sent;
}

// --- a place --------------------------------------------------------------------------------------------------------------------------

/**
 * What the family may do with a place: the API's own `capabilities` (cancel, read the venue); an unknown shape allows nothing. A request
 * that is only waiting offers a withdrawal but no venue; the venue also needs the place to be ACCEPTED.
 */
export function placeActions(place: Pick<GroupPlace, 'status' | 'capabilities'>): { cancel: boolean; venue: boolean } {
  return { cancel: place.capabilities?.canCancel === true, venue: place.capabilities?.canReadVenue === true && place.status === 'ACCEPTED' };
}

/** "Withdraw the request" while it waits, "End this place" once accepted. */
export const cancelKind = (status: PlaceStatus | undefined): 'withdraw' | 'end' => (status === 'REQUESTED' ? 'withdraw' : 'end');

/** What the tutor may do with a request or place of the roster, by its status (the API refuses the rest with 409). */
export function rosterActions(entry: Pick<RosterPlace, 'status'>): { accept: boolean; decline: boolean; remove: boolean } {
  return { accept: entry.status === 'REQUESTED', decline: entry.status === 'REQUESTED', remove: entry.status === 'ACCEPTED' };
}

/** Requests waiting for an answer, and accepted places, of a weekly time's roster. */
export function placeCounts(places: readonly Pick<RosterPlace, 'status'>[] | undefined): { waiting: number; accepted: number } {
  const list = places ?? [];
  return { waiting: list.filter((place) => place.status === 'REQUESTED').length, accepted: list.filter((place) => place.status === 'ACCEPTED' || place.status === 'COMPLETED').length };
}

// --- the venue the tutor gives -----------------------------------------------------------------------------------------------------

/** The venue the tutor types: 5 to 300 characters of plain text (the API checks again). */
export const VENUE_LIMITS = { min: 5, max: 300 } as const;

export type VenueProblem = 'short' | 'long';

export function venueProblem(text: string): VenueProblem | null {
  const length = [...text.trim()].length;
  if (length < VENUE_LIMITS.min) return 'short';
  if (length > VENUE_LIMITS.max) return 'long';
  return null;
}

/** What is sent: the trimmed text, or null while the form has a problem. */
export const venueToSend = (text: string): string | null => (venueProblem(text) ? null : text.trim());

/** The venue can be given or corrected while the weekly time lives (it is erased when the time ends or is cancelled). */
export const venueEditable = (status: string | undefined): boolean => status !== 'COMPLETED' && status !== 'CANCELLED';

/** Whether a weekly time of a home class can be published: it needs its venue first (the API asks too: 422 `tutoring.group_venue_required`). */
export const canPublishHome = (section: { venueGiven?: boolean | undefined }): boolean => section.venueGiven === true;

// --- the area and the price ------------------------------------------------------------------------------------------------------

/** The areas the tutor's ACTIVE home services cover, each once, named in the person's language: the choices of a home class's area. */
export function homeAreaOptions(
  services: readonly { deliveryMode?: string | undefined; status?: string | undefined; locations?: readonly { area?: { id?: string | undefined; name?: Readonly<Record<string, string>> | undefined } | undefined }[] | undefined }[] | undefined,
  name: (names: Readonly<Record<string, string>> | undefined) => string,
): { value: string; label: string }[] {
  const seen = new Map<string, string>();
  for (const service of services ?? []) {
    if (service.deliveryMode !== 'HOME' || service.status === 'PAUSED') continue;
    for (const location of service.locations ?? []) {
      const id = location.area?.id;
      if (id && !seen.has(id)) seen.set(id, name(location.area?.name));
    }
  }
  return [...seen.entries()].map(([value, label]) => ({ value, label: label || value }));
}

/** The one area a new home class starts with: the only one there is, else none (the tutor picks; it is never chosen for them). */
export const defaultHomeArea = (options: readonly { value: string }[]): string => (options.length === 1 ? (options[0]?.value ?? '') : '');

/** "Arranged with the tutor" (no price) or an informative amount "paid directly to the tutor": which line a home class shows. */
export const homePriceLine = (pricePerSessionMinor: number | undefined): 'arranged' | 'informative' => (pricePerSessionMinor === undefined ? 'arranged' : 'informative');

/** The name of an area in the person's language, else the first name there is (an area is a place, never an address). */
export function areaNameOf(area: GroupArea | undefined, locale: string): string {
  const names = area?.name;
  if (!names) return '';
  return names[locale] ?? names.en ?? Object.values(names)[0] ?? '';
}
