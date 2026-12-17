/**
 * Pure rules of how a tutor's services are shown to families (M44): the kind of a service (its icon and words), its prices in
 * order, the lowest price, the levels a tutor teaches grouped for the expandable list, the link a family shares. Amounts are the
 * API's whole minor units with their currency code; this file does no currency arithmetic beyond picking the lowest of one currency.
 */
import { localName } from '@/lib/tutor-directory/model';
import type { CardService, DirectoryProfile, PriceView, ProfileService } from '@/lib/tutor-directory/types';

export type ServiceKind = 'ONLINE_VIDEO' | 'ONLINE_AUDIO' | 'HOME';

/** What a service is, from its delivery mode and media format: one word and one icon per kind. */
export function serviceKind(service: Pick<CardService, 'deliveryMode' | 'mediaFormat'>): ServiceKind {
  if (service.deliveryMode === 'HOME') return 'HOME';
  return service.mediaFormat === 'AUDIO' ? 'ONLINE_AUDIO' : 'ONLINE_VIDEO';
}

const KIND_ORDER: readonly ServiceKind[] = ['ONLINE_VIDEO', 'ONLINE_AUDIO', 'HOME'];

/** The distinct kinds of a card's services, in a fixed order, individual lessons only (group classes have their own cards). */
export function cardKinds(services: readonly CardService[] | undefined): ServiceKind[] {
  const kinds = new Set((services ?? []).filter((service) => service.teachingType !== 'GROUP').map(serviceKind));
  return KIND_ORDER.filter((kind) => kinds.has(kind));
}

/** Prices by lesson length, shortest first. Nothing is dropped or invented. */
export function pricesByLength(prices: readonly PriceView[] | undefined): PriceView[] {
  return [...(prices ?? [])].sort((a, b) => (a.durationMinutes ?? 0) - (b.durationMinutes ?? 0));
}

/** The cheapest lesson of a list of services (of the currency of the first price: amounts of two currencies are never compared). */
export function lowestPrice(services: readonly Pick<ProfileService, 'prices'>[] | undefined): PriceView | undefined {
  const all = (services ?? []).flatMap((service) => service.prices ?? []).filter((price) => price.priceMinor !== undefined && price.currencyCode);
  const currency = all[0]?.currencyCode;
  return all.filter((price) => price.currencyCode === currency).sort((a, b) => (a.priceMinor ?? 0) - (b.priceMinor ?? 0))[0];
}

/** Individual services only (the booking sheet does not know group classes). */
export function individualServices<T extends Pick<ProfileService, 'teachingType'>>(services: readonly T[] | undefined): T[] {
  return (services ?? []).filter((service) => service.teachingType !== 'GROUP');
}

/** The service a booking sheet opens on: the first one the API says can be booked, else the first. */
export function defaultService<T extends Pick<ProfileService, 'canBook'>>(services: readonly T[]): T | undefined {
  return services.find((service) => service.canBook === true) ?? services[0];
}

// --- levels ------------------------------------------------------------------------------------------------------------

export interface LevelGroup {
  key: string;
  name: string;
  sequence: number;
  subjects: string[];
}

interface LevelRef {
  id?: string | undefined;
  name?: Readonly<Record<string, string>> | undefined;
  sequence?: number | undefined;
}
type SubjectLike = Pick<NonNullable<DirectoryProfile['subjects']>[number], 'name' | 'curriculumSubject' | 'levelFrom' | 'levelTo'>;

/**
 * Subjects grouped under each level they are taught at, in level order: a subject taught "Grade 7 to Grade 9" appears under each
 * of the three when the curriculum's levels are known, else under its two ends. A subject with no level is returned apart. The
 * names are the tutor's own subject names.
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
    const name = subject.name ?? '';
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

// --- the card's grades and days ----------------------------------------------------------------------------------------

/** One subject of a card with the levels the tutor linked to it (`subjectLevels`): the name and the two ends of the range, either may be empty. */
export function subjectLevelParts(subject: SubjectLike, locale: string): { name: string; from: string; to: string } {
  const from = localName(subject.levelFrom?.name, locale);
  const to = localName(subject.levelTo?.name, locale);
  return { name: subject.name ?? '', from, to: to && to !== from ? to : '' };
}

/** The subjects of a card with their grades; the plain subject names when the API sent no `subjectLevels`. */
export function cardSubjects(card: { subjectLevels?: readonly SubjectLike[] | undefined; subjects?: readonly string[] | undefined }, locale: string): { name: string; from: string; to: string }[] {
  const linked = (card.subjectLevels ?? []).map((subject) => subjectLevelParts(subject, locale)).filter((part) => part.name);
  return linked.length > 0 ? linked : (card.subjects ?? []).map((name) => ({ name, from: '', to: '' }));
}

/** A bio longer than this many characters (or with this many line breaks) is folded to a few lines with "Read more". */
export const BIO_FOLD_CHARS = 240;
export const BIO_FOLD_BREAKS = 4;

/** Whether a text is long enough to fold. Display only: the whole text is always one tap away and is read in full by a screen reader. */
export function isLongText(text: string | undefined, maxChars: number = BIO_FOLD_CHARS, maxBreaks: number = BIO_FOLD_BREAKS): boolean {
  if (!text) return false;
  return text.length > maxChars || text.split('\n').length - 1 >= maxBreaks;
}

/** The first `max` items of a list for a compact card and how many were left out (the "+N"). */
export function firstWithMore<T>(items: readonly T[], max: number): { shown: T[]; more: number } {
  return { shown: items.slice(0, Math.max(0, max)), more: Math.max(0, items.length - max) };
}

/** The ISO days (1 = Monday) of a card's `availableDays` that are real, once each, in week order; `all` when every day is there. */
export function availableDaysSummary(days: readonly number[] | undefined): { all: boolean; days: number[] } {
  const list = [...new Set((days ?? []).filter((day) => Number.isInteger(day) && day >= 1 && day <= 7))].sort((a, b) => a - b);
  return { all: list.length === 7, days: list };
}

// --- qualifications ----------------------------------------------------------------------------------------------------

/** The degrees and the certificates apart (the design's "Education" and "Certifications"); the API's order is kept inside each. */
export function splitQualifications<T extends { type?: string | undefined }>(items: readonly T[] | undefined): { education: T[]; certifications: T[] } {
  const education: T[] = [];
  const certifications: T[] = [];
  for (const item of items ?? []) (item.type === 'DEGREE' || item.type === 'DIPLOMA' ? education : certifications).push(item);
  return { education, certifications };
}

// --- sharing -----------------------------------------------------------------------------------------------------------

/**
 * The web link of a tutor's profile, for the system share sheet: the site's own address (`EXPO_PUBLIC_WEB_URL`, set where the web
 * is served), the language segment and the tutor id, nothing else. Null when no address is set or it is not http(s): the Share
 * button is then not offered. The page behind it asks the person to sign in like any other.
 */
export function tutorShareUrl(webBase: string | undefined, locale: string, tutorId: string | undefined): string | null {
  if (!webBase || !tutorId || !/^[0-9a-f-]{36}$/i.test(tutorId) || !/^[a-z]{2,3}(-[A-Za-z0-9]+)*$/.test(locale)) return null;
  // No `URL` here: the phone's runtime does not implement `origin`. Only the origin form (scheme, host, optional port) is accepted.
  const origin = /^(https?:\/\/[A-Za-z0-9.-]+(?::\d{1,5})?)\/*$/.exec(webBase.trim())?.[1];
  return origin ? `${origin}/${locale}/tutor-directory/${tutorId}` : null;
}

// --- why a service cannot be booked ------------------------------------------------------------------------------------

/**
 * Why "Continue" is off in the booking sheet. When the API names a reason (`bookingUnavailableReason`) the sheet names it;
 * `canBook` false without one is the general sentence; `canBook` true has no block at all (Continue needs only a chosen time).
 */
export type BookingUnavailableReason = NonNullable<ProfileService['bookingUnavailableReason']>;
export type BookingBlock = 'cannotBook' | BookingUnavailableReason;

const REASONS: readonly BookingUnavailableReason[] = ['MARKETPLACE_OFF', 'MINORS_REQUIREMENTS_MISSING', 'SERVICE_PAUSED', 'PAYMENTS_OFF'];

export function bookingBlock(service: Pick<ProfileService, 'canBook' | 'bookingUnavailableReason'> | undefined): BookingBlock | null {
  if (service?.canBook === true) return null;
  const reason = service?.bookingUnavailableReason;
  return reason && REASONS.includes(reason) ? reason : 'cannotBook';
}
