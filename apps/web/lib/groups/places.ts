/**
 * Pure rules of HOME group classes (M47d): a class taught at a place, with no money through the platform. A family **requests a place**,
 * the tutor accepts or declines, and only an accepted place is a seat. What the screens may do follows what the API sends (the item's
 * `capabilities`, the weekly time's `venueGiven`, a place's `status`); nothing here is policy. The venue (where the tutor teaches) is the
 * most sensitive field of these screens: it is read only on demand (`lib/groups/venue.ts`) and nothing in this file touches it.
 */
import { ApiRequestError } from "@/lib/api-error";
import { hasProblemCode } from "@/lib/console/errors";
import type { Tone } from "@/lib/tutors/view";
import type { ClassMine, DeliveryMode, GroupArea, GroupPlace, PlaceReason, PlaceStatus, RosterPlace } from "./types";
import { FAMILY_PLACE_REASONS, PLACE_STATUSES, TUTOR_PLACE_REASONS } from "./types";

export const PLACES_HREF = "/tutoring/group-enrolments";
export const placeHref = (placeId: string) => `/tutoring/group-places/${placeId}`;

/** A class without a delivery mode (an answer from before M47d) is an online one. */
export const isHomeClass = (mode: DeliveryMode | string | undefined): boolean => mode === "HOME";

export const knownPlaceStatus = (status: string | undefined): PlaceStatus => (PLACE_STATUSES.includes(status as PlaceStatus) ? (status as PlaceStatus) : "REQUESTED");

export function placeTone(status: PlaceStatus | undefined): Tone {
  switch (status) {
    case "ACCEPTED":
    case "COMPLETED":
      return "good";
    case "DECLINED":
    case "CANCELLED":
      return "bad";
    default:
      return "neutral";
  }
}

/** The reasons each side may give (the API's closed lists). */
export const familyReasons = () => FAMILY_PLACE_REASONS;
export const tutorReasons = () => TUTOR_PLACE_REASONS;

/** The words' key of a reason code the app does not know ("other"). */
export function knownPlaceReason(code: string | undefined): PlaceReason | "EXPIRED" | "SYSTEM" {
  if (code && [...FAMILY_PLACE_REASONS, ...TUTOR_PLACE_REASONS].includes(code as PlaceReason)) return code as PlaceReason;
  if (code === "EXPIRED") return "EXPIRED";
  return "SYSTEM";
}

/** What went wrong with a request for a place, as the page needs to tell it. */
export type PlaceProblem = "sectionFull" | "closed" | "alreadyRequested" | "learnerBusy" | "notEligible" | "homeDisabled" | "gone" | "expired" | "other";

export function placeProblemOf(error: unknown): PlaceProblem {
  if (hasProblemCode(error, "tutoring.section_full")) return "sectionFull";
  if (hasProblemCode(error, "tutoring.enrolment_closed")) return "closed";
  if (hasProblemCode(error, "tutoring.already_enrolled")) return "alreadyRequested";
  if (hasProblemCode(error, "tutoring.learner_busy")) return "learnerBusy";
  if (hasProblemCode(error, "tutoring.learner_not_eligible") || hasProblemCode(error, "tutoring.learner_unavailable")) return "notEligible";
  if (hasProblemCode(error, "tutoring.home_disabled") || hasProblemCode(error, "tutoring.group_classes_disabled")) return "homeDisabled";
  if (hasProblemCode(error, "tutoring.group_place_expired")) return "expired";
  if (error instanceof ApiRequestError && error.status === 404) return "gone";
  return "other";
}

/** A problem after which the page sends the family back to the weekly times. */
export const placeSendsBackToTimes = (problem: PlaceProblem): boolean => problem === "sectionFull" || problem === "closed" || problem === "gone";

/** The venue the tutor typed: 5 to 300 characters (the API checks again). */
export const VENUE_LIMITS = { min: 5, max: 300 } as const;

export type VenueProblem = "short" | "long";

export function venueProblem(text: string): VenueProblem | null {
  const length = [...text.trim()].length;
  if (length < VENUE_LIMITS.min) return "short";
  if (length > VENUE_LIMITS.max) return "long";
  return null;
}

/**
 * What the family may do with a place: the API's own `capabilities` (cancel, read the venue); an unknown shape allows nothing.
 * A request that is only waiting offers cancel but no venue.
 */
export function placeActions(place: Pick<GroupPlace, "status" | "capabilities">): { cancel: boolean; venue: boolean } {
  return { cancel: place.capabilities?.canCancel === true, venue: place.capabilities?.canReadVenue === true && place.status === "ACCEPTED" };
}

/** What the tutor may do with a request or place of the roster, by its status (the API refuses the rest with 409). */
export function rosterActions(entry: Pick<RosterPlace, "status">): { accept: boolean; decline: boolean; remove: boolean } {
  return { accept: entry.status === "REQUESTED", decline: entry.status === "REQUESTED", remove: entry.status === "ACCEPTED" };
}

/** Requests waiting for an answer, and accepted places, of a weekly time's roster. */
export function placeCounts(places: readonly Pick<RosterPlace, "status">[] | undefined): { waiting: number; accepted: number } {
  const list = places ?? [];
  return { waiting: list.filter((p) => p.status === "REQUESTED").length, accepted: list.filter((p) => p.status === "ACCEPTED" || p.status === "COMPLETED").length };
}

/** Whether a weekly time of a home class can be published: it needs its venue first (the API asks it too: 422). */
export const canPublishHome = (section: { venueGiven?: boolean | undefined }): boolean => section.venueGiven === true;

/** The areas the tutor's ACTIVE home services cover, each once, named in the person's language: the choices of a home class's area. */
export function homeAreaOptions(
  services: readonly { deliveryMode?: string | undefined; status?: string | undefined; locations?: readonly { area?: GroupArea | undefined }[] | undefined }[] | undefined,
  name: (names: Readonly<Record<string, string>> | undefined) => string,
): { value: string; label: string }[] {
  const seen = new Map<string, string>();
  for (const service of services ?? []) {
    if (service.deliveryMode !== "HOME" || service.status === "PAUSED") continue;
    for (const location of service.locations ?? []) {
      const id = location.area?.id;
      if (id && !seen.has(id)) seen.set(id, name(location.area?.name));
    }
  }
  return [...seen.entries()].map(([value, label]) => ({ value, label: label || value }));
}

/** "Arranged with the tutor" (no price) or an informative amount "paid directly to the tutor": which line a home class shows. */
export const homePriceLine = (pricePerSessionMinor: number | undefined): "arranged" | "informative" => (pricePerSessionMinor === undefined ? "arranged" : "informative");

/** The class's delivery for a draft or a card: a class made before M47d, or one that says nothing, is online. */
export const deliveryOf = (mine: Pick<ClassMine, "deliveryMode">): "ONLINE" | "HOME" => (mine.deliveryMode === "HOME" ? "HOME" : "ONLINE");
