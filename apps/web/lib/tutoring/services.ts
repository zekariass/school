/**
 * Pure rules of how a tutor's services are shown to families (M44w): the kind of a service (its icon and words), its prices
 * in order, the lowest price, the levels a tutor teaches grouped for the expandable list. Amounts are the API's whole minor
 * units with their currency code; this file does no currency arithmetic beyond picking the lowest of one currency.
 */
import type { components } from "@school/api-client";
import { localName } from "@/lib/tutor-directory/view";
import type { CardService, PriceView, ProfileService } from "./types";

type S = components["schemas"];

export type ServiceKind = "ONLINE_VIDEO" | "ONLINE_AUDIO" | "HOME";

/** What a service is, from its delivery mode and media format: one word and one icon per kind. */
export function serviceKind(service: Pick<CardService, "deliveryMode" | "mediaFormat" | "teachingType">): ServiceKind {
  if (service.deliveryMode === "HOME") return "HOME";
  return service.mediaFormat === "AUDIO" ? "ONLINE_AUDIO" : "ONLINE_VIDEO";
}

/** The distinct kinds of a card's services, in a fixed order, individual lessons only (group classes have their own cards). */
export function cardKinds(services: readonly CardService[] | undefined): ServiceKind[] {
  const kinds = new Set((services ?? []).filter((service) => service.teachingType !== "GROUP").map(serviceKind));
  return (["ONLINE_VIDEO", "ONLINE_AUDIO", "HOME"] as const).filter((kind) => kinds.has(kind));
}

/** Prices by lesson length, shortest first. Nothing is dropped or invented. */
export function pricesByLength(prices: readonly PriceView[] | undefined): PriceView[] {
  return [...(prices ?? [])].sort((a, b) => (a.durationMinutes ?? 0) - (b.durationMinutes ?? 0));
}

/** The cheapest lesson of a list of services (of the currency of the first price: amounts of two currencies are never compared). */
export function lowestPrice(services: readonly Pick<ProfileService, "prices">[] | undefined): PriceView | undefined {
  const all = (services ?? []).flatMap((service) => service.prices ?? []).filter((price) => price.priceMinor !== undefined && price.currencyCode);
  const currency = all[0]?.currencyCode;
  return all.filter((price) => price.currencyCode === currency).sort((a, b) => (a.priceMinor ?? 0) - (b.priceMinor ?? 0))[0];
}

/** The services a family can still act on: the ones the API says can be booked. */
export function bookableServices<T extends Pick<ProfileService, "canBook">>(services: readonly T[] | undefined): T[] {
  return (services ?? []).filter((service) => service.canBook === true);
}

/** The services the booking panel offers: individual ones with an id. No such service, no panel. */
export function offeredServices<T extends Pick<ProfileService, "teachingType" | "id">>(services: readonly T[] | undefined): T[] {
  return individualServices(services).filter((service) => Boolean(service.id));
}

/** Individual services only (the booking panel does not know group classes). */
export function individualServices<T extends Pick<ProfileService, "teachingType">>(services: readonly T[] | undefined): T[] {
  return (services ?? []).filter((service) => service.teachingType !== "GROUP");
}

// --- levels ------------------------------------------------------------------------------------------------------------

export interface LevelGroup {
  key: string;
  name: string;
  sequence: number;
  subjects: string[];
}

type LevelRef = Pick<S["TutorLevelRef"], "id" | "name" | "sequence">;
type SubjectLike = Pick<S["TutorDirectorySubject"], "name" | "curriculumSubject" | "levelFrom" | "levelTo">;

/**
 * Subjects grouped under each level they are taught at, in level order: a subject taught "Grade 7 to Grade 9" appears under
 * each of the three when the curriculum's levels are known, else under its two ends. A subject with no level is returned
 * apart. The names are the tutor's own subject names.
 */
export function groupByLevel(
  subjects: readonly SubjectLike[] | undefined,
  curriculumLevels: readonly (LevelRef & { versionId?: string | undefined })[] | undefined,
  versionOf: (curriculumSubjectId: string | undefined) => string | undefined,
  locale: string,
): { groups: LevelGroup[]; withoutLevel: string[] } {
  const groups = new Map<string, LevelGroup>();
  const withoutLevel: string[] = [];
  const add = (level: LevelRef, name: string) => {
    const key = level.id ?? String(level.sequence ?? name);
    const group = groups.get(key) ?? { key, name: localName(level.name, locale), sequence: level.sequence ?? 0, subjects: [] };
    if (!group.subjects.includes(name)) group.subjects.push(name);
    groups.set(key, group);
  };
  for (const subject of subjects ?? []) {
    const name = subject.name ?? "";
    const from = subject.levelFrom;
    if (!from) {
      if (name) withoutLevel.push(name);
      continue;
    }
    const to = subject.levelTo ?? from;
    const low = Math.min(from.sequence ?? 0, to.sequence ?? 0);
    const high = Math.max(from.sequence ?? 0, to.sequence ?? 0);
    const version = versionOf(subject.curriculumSubject?.id);
    const between = (curriculumLevels ?? []).filter((level) => (!version || level.versionId === version) && (level.sequence ?? -1) >= low && (level.sequence ?? -1) <= high);
    for (const level of between.length > 0 ? between : [from, to]) add(level, name);
  }
  return { groups: [...groups.values()].sort((a, b) => a.sequence - b.sequence), withoutLevel };
}

// --- the card's subjects and days ---------------------------------------------------------------------------------------

type CardSubject = Pick<S["TutorDirectorySubject"], "name" | "levelFrom" | "levelTo">;

/** A subject of a card with the grades it is taught at ("Grade 7 to Grade 9", "Grade 7", or none). */
export function subjectWithLevels(subject: CardSubject, locale: string, range: (from: string, to: string) => string): { name: string; levels: string } {
  const from = localName(subject.levelFrom?.name, locale);
  const to = localName(subject.levelTo?.name, locale);
  const levels = from && to && from !== to ? range(from, to) : from || to;
  return { name: subject.name ?? "", levels };
}

/** The ISO days (1 = Monday) a tutor has a weekly window on, as the API sent them: sorted, distinct, only 1 to 7. */
export function availableDaysOf(days: readonly number[] | undefined): number[] {
  return [...new Set((days ?? []).filter((day) => Number.isInteger(day) && day >= 1 && day <= 7))].sort((a, b) => a - b);
}

// --- why a service can't be booked ------------------------------------------------------------------------------------

export const UNAVAILABLE_REASONS = ["MARKETPLACE_OFF", "MINORS_REQUIREMENTS_MISSING", "SERVICE_PAUSED", "PAYMENTS_OFF"] as const;
export type UnavailableReason = (typeof UNAVAILABLE_REASONS)[number];

/** The reason the API names for a service that can't be booked, only if this app has words for it (never a guess). */
export function unavailableReasonOf(service: Pick<ProfileService, "bookingUnavailableReason"> | undefined): UnavailableReason | null {
  const reason = service?.bookingUnavailableReason;
  return reason && (UNAVAILABLE_REASONS as readonly string[]).includes(reason) ? reason : null;
}
