/**
 * Pure rules of home tutorials on the phone (M48p): the request form (a learner, the family's area, one to five preferred times
 * chosen as the person's own wall clock and turned into instants in the person's zone, optional requirements), the address form,
 * how a refusal reads, the chips, the choice of which times are agreed. The API decides everything (who may ask, who may answer,
 * what the address is and who may read it); this file only turns what it answered into what to show and what the person chose into
 * what to send. Nothing here touches storage, a route, a log or React, and no price appears anywhere: home lessons have no payment
 * on the platform.
 */
import { ApiRequestError } from '@/lib/api-error';
import { addDays, parseIso } from '@/lib/calendar/civil';
import { instantOf, zonedParts } from '@/lib/calendar/zone';
import { isUuid, type Tone } from '@/lib/lessons/rules';

import { ALL_REASONS, AGE_BANDS, HOME_STATUSES, type AgeBand, type HomeReason, type HomeRequestCreate, type HomeStatus, type HomeTime, type TimeOption } from './types';

export { isUuid };

const hasProblemCode = (error: unknown, ...codes: string[]): boolean => error instanceof ApiRequestError && codes.includes(error.problem?.code ?? '');

/** The limits of the API's request: one to five times, requirements of at most 1,000 characters, an address of 5 to 300. */
export const TIMES_MAX = 5;
export const REQUIREMENTS_MAX = 1000;
export const ADDRESS_MIN = 5;
export const ADDRESS_MAX = 300;
export const DEFAULT_LENGTH = 60;

// --- chips ---------------------------------------------------------------------------------------------------------------

export function knownStatus(status: string | undefined): HomeStatus {
  return (HOME_STATUSES as readonly string[]).includes(status ?? '') ? (status as HomeStatus) : 'REQUESTED';
}

/** The tone of a request's chip. The words are always there too. */
export function statusTone(status: HomeStatus | undefined): Tone {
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

/** A reason code the screens have words for; a code the app does not know yet is "another reason", never a raw code. */
export function knownReason(code: string | undefined): HomeReason {
  return (ALL_REASONS as readonly string[]).includes(code ?? '') ? (code as HomeReason) : 'OTHER';
}

export function knownAgeBand(band: string | undefined): AgeBand {
  return (AGE_BANDS as readonly string[]).includes(band ?? '') ? (band as AgeBand) : 'UNKNOWN';
}

/** Whether a request is over (nothing more can be done with it; its learner and text may be withheld). */
export const isEnded = (status: HomeStatus | undefined): boolean => status === 'DECLINED' || status === 'CANCELLED' || status === 'COMPLETED';

/** Whether a request still waits for an answer from somebody. */
export const isOpen = (status: HomeStatus | undefined): boolean => status === 'REQUESTED' || status === 'PROPOSED' || status === 'ACCEPTED';

/** The status filters of both lists: the API's own statuses, in the order a person thinks of them. */
export const FILTER_STATUSES: readonly HomeStatus[] = ['REQUESTED', 'PROPOSED', 'ACCEPTED', 'COMPLETED', 'DECLINED', 'CANCELLED'];

// --- the request form ----------------------------------------------------------------------------------------------------

/** One preferred time as chosen: the date and the clock on the person's own wall, and a length. Both blank means the row is unused. */
export interface TimeRow {
  /** `YYYY-MM-DD` */
  date: string;
  /** `HH:mm` */
  time: string;
  minutes: number | null;
}

export const blankRow = (minutes: number | null): TimeRow => ({ date: '', time: '', minutes });

/** A row the phone starts with: the earliest day the form offers, no start chosen yet. */
export const startRow = (date: string, minutes: number | null): TimeRow => ({ date, time: '', minutes });

export interface RequestDraft {
  learnerId: string;
  areaId: string;
  times: TimeRow[];
  requirements: string;
}

export const emptyDraft = (date: string, minutes: number | null): RequestDraft => ({ learnerId: '', areaId: '', times: [startRow(date, minutes)], requirements: '' });

/** What the form is checked against: the tutor, the service, the person's zone, the clock and the service's own limits. */
export interface RequestContext {
  tutorId: string;
  serviceId: string;
  /** The person's own zone (their place): the times are chosen on its wall and sent as instants. */
  zone: string;
  /** The form's clock (milliseconds). */
  now: number;
  /** The service's notice and horizon, when the profile says them (the API checks again). */
  minNoticeHours?: number | undefined;
  horizonDays?: number | undefined;
}

export type TimeProblem = 'incomplete' | 'invalid' | 'past' | 'tooSoon' | 'tooFar' | 'duplicate';

export interface RequestProblems {
  learner: boolean;
  area: boolean;
  /** No time at all. */
  noTimes: boolean;
  /** One entry per row of the draft (null: the row is fine or unused). */
  rows: (TimeProblem | null)[];
  requirementsTooLong: boolean;
}

const isBlank = (row: TimeRow) => !row.date && !row.time;

/** `HH:mm` as minutes after midnight, or null. */
export function minutesOf(time: string): number | null {
  const match = /^(\d{2}):(\d{2})$/.exec(time);
  if (!match) return null;
  const hours = Number(match[1]);
  const minutes = Number(match[2]);
  return hours < 24 && minutes < 60 ? hours * 60 + minutes : null;
}

/** The instant of a chosen row, or null when it is incomplete or does not exist on the person's wall clock (a clock change's gap). */
export function rowInstant(row: TimeRow, zone: string): Date | null {
  if (!row.date || !row.time || !parseIso(row.date)) return null;
  const minutes = minutesOf(row.time);
  if (minutes === null) return null;
  const at = instantOf(row.date, minutes, zone);
  if (Number.isNaN(at)) return null;
  // `instantOf` moves a time that does not exist onward, as clocks do; the API would then hear a different time than the one chosen.
  const back = zonedParts(at, zone);
  if (back.date !== row.date || back.minutes !== minutes) return null;
  return new Date(at);
}

type TimeContext = Pick<RequestContext, 'zone' | 'now' | 'minNoticeHours' | 'horizonDays'>;

/** The problems of the chosen times alone (the request form and the tutor's proposal share them). */
export function timeProblems(times: readonly TimeRow[], ctx: TimeContext): { rows: (TimeProblem | null)[]; noTimes: boolean } {
  const seen = new Set<number>();
  let used = 0;
  const rows = times.map((row): TimeProblem | null => {
    if (isBlank(row)) return null;
    used += 1;
    if (!row.date || !row.time || !row.minutes) return 'incomplete';
    const instant = rowInstant(row, ctx.zone);
    if (!instant) return 'invalid';
    const at = instant.getTime();
    if (at <= ctx.now) return 'past';
    if (ctx.minNoticeHours && at < ctx.now + ctx.minNoticeHours * 3_600_000) return 'tooSoon';
    if (ctx.horizonDays && at > ctx.now + ctx.horizonDays * 86_400_000) return 'tooFar';
    if (seen.has(at)) return 'duplicate';
    seen.add(at);
    return null;
  });
  return { rows, noTimes: used === 0 };
}

/** The chosen rows as the API's time options: instants (UTC, whole minutes), earliest first; blank rows are left out. Call it only when `timeProblems` found none. */
export function timeOptions(times: readonly TimeRow[], zone: string): TimeOption[] {
  const options = times.flatMap((row) => {
    const instant = isBlank(row) ? null : rowInstant(row, zone);
    return instant && row.minutes ? [{ startsAt: instant.toISOString(), durationMinutes: row.minutes }] : [];
  });
  return options.sort((a, b) => a.startsAt.localeCompare(b.startsAt));
}

/** The tutor's proposal: the chosen times as options, or null while there is a problem or no time at all. */
export function buildProposal(times: readonly TimeRow[], ctx: TimeContext): TimeOption[] | null {
  const check = timeProblems(times, ctx);
  if (check.noTimes || check.rows.some((row) => row !== null)) return null;
  return timeOptions(times, ctx.zone);
}

export function requestProblems(draft: RequestDraft, ctx: RequestContext): RequestProblems {
  const { rows, noTimes } = timeProblems(draft.times, ctx);
  return {
    learner: !draft.learnerId,
    area: !draft.areaId,
    noTimes,
    rows,
    requirementsTooLong: draft.requirements.trim().length > REQUIREMENTS_MAX,
  };
}

export function hasRequestProblems(problems: RequestProblems): boolean {
  return problems.learner || problems.area || problems.noTimes || problems.requirementsTooLong || problems.rows.some((row) => row !== null);
}

/**
 * The request the API takes, or null while the form has a problem. The times are the chosen rows turned into instants (UTC, whole
 * minutes) and sorted, the requirements are trimmed and left out when empty. An address is never part of it: it is given only
 * after the tutor has accepted.
 */
export function buildRequest(draft: RequestDraft, ctx: RequestContext): HomeRequestCreate | null {
  if (hasRequestProblems(requestProblems(draft, ctx))) return null;
  const requirements = draft.requirements.trim();
  return {
    tutorId: ctx.tutorId,
    serviceId: ctx.serviceId,
    learnerId: draft.learnerId,
    areaId: draft.areaId,
    preferredTimes: timeOptions(draft.times, ctx.zone),
    ...(requirements ? { requirements } : {}),
  };
}

/** The remaining characters of the requirements (negative when over). */
export const requirementsRemaining = (text: string): number => REQUIREMENTS_MAX - text.trim().length;

const distinct = (values: readonly (number | undefined)[] | undefined): number[] => [...new Set((values ?? []).filter((n): n is number => typeof n === 'number' && n > 0))].sort((a, b) => a - b);

/**
 * The lengths a form offers, so a person cannot pick one the API refuses (it accepts the platform's `tutoring.durations`): the
 * service's own priced lengths, else the platform's list, else the lengths of the request being answered (`fallback`), else an hour.
 */
export function lengthsFor(serviceLengths: readonly (number | undefined)[] | undefined, platform: readonly number[] | undefined, fallback?: readonly (number | undefined)[]): number[] {
  for (const list of [distinct(serviceLengths), distinct(platform), distinct(fallback)]) if (list.length > 0) return list;
  return [DEFAULT_LENGTH];
}

/** The length a new row starts with: an hour when it is offered, else the shortest. */
export const defaultLength = (lengths: readonly number[]): number => (lengths.includes(DEFAULT_LENGTH) ? DEFAULT_LENGTH : (lengths[0] ?? DEFAULT_LENGTH));

/** A row whose length is not (or no longer) offered gets the default length (the lengths may arrive after the row was made). */
export const withOfferedLength = (row: TimeRow, lengths: readonly number[]): TimeRow => (row.minutes && lengths.includes(row.minutes) ? row : { ...row, minutes: defaultLength(lengths) });

/** The family's areas of a service as the picker offers them: each area once, in the order the API sent them. */
export function areaOptions(places: readonly { area?: { id?: string; name?: Readonly<Record<string, string>> } | undefined }[] | undefined, nameOf: (name: Readonly<Record<string, string>> | undefined) => string): { value: string; label: string }[] {
  const seen = new Set<string>();
  const out: { value: string; label: string }[] = [];
  for (const place of places ?? []) {
    const id = place.area?.id;
    if (!id || seen.has(id)) continue;
    seen.add(id);
    out.push({ value: id, label: nameOf(place.area?.name) || id });
  }
  return out;
}

/** The area a form starts with: the only one there is, else none (the family picks; it is never chosen for them). */
export const defaultArea = (options: readonly { value: string }[]): string => (options.length === 1 ? (options[0]?.value ?? '') : '');

/** The earliest day a row may start on and the last one the stepper reaches, in the person's zone (the API checks notice and horizon again). */
export function dayRange(today: string, minNoticeHours: number | undefined, horizonDays: number | undefined): { first: string; last: string } {
  const first = minNoticeHours && minNoticeHours >= 24 ? addDays(today, Math.floor(minNoticeHours / 24)) : today;
  const last = addDays(today, Math.max(1, horizonDays ?? 365));
  return { first, last: last < first ? first : last };
}

/** The start times offered for a row: every quarter hour of the day (`HH:mm`). */
export const QUARTER_MARKS: readonly string[] = Array.from({ length: 96 }, (_, index) => `${String(Math.floor(index / 4)).padStart(2, '0')}:${String((index % 4) * 15).padStart(2, '0')}`);

// --- the address form ----------------------------------------------------------------------------------------------------

export type AddressProblem = 'required' | 'short' | 'long';

/** Checks the typed address (plain text, 5 to 300 characters once trimmed). */
export function addressProblem(text: string): AddressProblem | null {
  const value = text.trim();
  if (!value) return 'required';
  if (value.length < ADDRESS_MIN) return 'short';
  return value.length > ADDRESS_MAX ? 'long' : null;
}

/** What is sent: the trimmed text, or null when it does not pass. */
export const addressToSend = (text: string): string | null => (addressProblem(text) ? null : text.trim());

// --- choosing which times are agreed ----------------------------------------------------------------------------------

/** The identity of a time as the API compares it: the exact start it sent and the length. */
export const timeKey = (time: Pick<HomeTime, 'startsAt' | 'durationMinutes'>): string => `${time.startsAt ?? ''}|${time.durationMinutes ?? 0}`;

export type Agreement = { ok: true; times: TimeOption[] | undefined } | { ok: false };

/**
 * The times to agree to. Every one ticked sends nothing, which the API reads as "all of them"; a subset is sent exactly as the
 * API gave it. Nothing ticked is not an answer.
 */
export function chooseAgreed(options: readonly HomeTime[], selected: ReadonlySet<string>): Agreement {
  const chosen = options.filter((time) => selected.has(timeKey(time)));
  if (chosen.length === 0) return { ok: false };
  if (chosen.length === options.length) return { ok: true, times: undefined };
  return { ok: true, times: chosen.flatMap((time) => (time.startsAt && time.durationMinutes ? [{ startsAt: time.startsAt, durationMinutes: time.durationMinutes }] : [])) };
}

/** Every time of a list selected (what a form starts with). */
export const allSelected = (options: readonly HomeTime[]): Set<string> => new Set(options.map(timeKey));

/** Ticks or unticks one time, returning a new set. */
export function toggled(selected: ReadonlySet<string>, key: string): Set<string> {
  const next = new Set(selected);
  if (next.has(key)) next.delete(key);
  else next.add(key);
  return next;
}

/** The times of a request that apply now: the agreed ones once there are some, else the proposed, else the preferred. */
export function currentTimes(request: { status?: HomeStatus | undefined; agreedTimes?: readonly HomeTime[] | undefined; proposedTimes?: readonly HomeTime[] | undefined; preferredTimes?: readonly HomeTime[] | undefined }): { kind: 'agreed' | 'proposed' | 'preferred'; times: HomeTime[] } {
  if ((request.agreedTimes?.length ?? 0) > 0) return { kind: 'agreed', times: [...(request.agreedTimes ?? [])] };
  if (request.status === 'PROPOSED' && (request.proposedTimes?.length ?? 0) > 0) return { kind: 'proposed', times: [...(request.proposedTimes ?? [])] };
  return { kind: 'preferred', times: [...(request.preferredTimes ?? [])] };
}

/** Whether the request's own clock has run out (the API refuses every answer from that moment, whether or not the job has ended it). */
export function hasExpired(expiresAt: string | undefined, status: HomeStatus | undefined, now: number): boolean {
  if (status !== 'REQUESTED' && status !== 'PROPOSED') return false;
  const end = expiresAt ? Date.parse(expiresAt) : Number.NaN;
  return !Number.isNaN(end) && now >= end;
}

/** The line about who ended a request that is over, worded for the side that reads it (the family's "you" is the tutor's "the family"). */
export type ClosedLine = 'expired' | 'bySystem' | 'byTutor' | 'byFamily' | 'byFamilyForTutor' | 'byYou' | 'generic';

export function closedLine(request: { closedBy?: string | undefined; reasonCode?: string | undefined }, side: 'family' | 'tutor'): ClosedLine {
  if (request.closedBy === 'SYSTEM') return request.reasonCode === 'EXPIRED' ? 'expired' : 'bySystem';
  if (request.closedBy === 'TUTOR') return side === 'family' ? 'byTutor' : 'byYou';
  if (request.closedBy === 'FAMILY') return side === 'family' ? 'byFamily' : 'byFamilyForTutor';
  return 'generic';
}

// --- how a refusal reads -------------------------------------------------------------------------------------------------------

export type HomeProblem = 'notAvailable' | 'exists' | 'expired' | 'busy' | 'timesPassed' | 'state' | 'notFinished' | 'disabled' | 'keyMissing' | 'rateLimited' | 'other';

/**
 * What a refused call means for the screen. A 404 is one sentence ("not available": the API never says why, and neither does the
 * screen), a 503 for a missing address key is "the address cannot be shared yet", and everything else is shown in the API's own
 * words (the kind only picks a next step).
 */
export function homeProblemOf(error: unknown): HomeProblem {
  if (!(error instanceof ApiRequestError)) return 'other';
  if (error.status === 404) return 'notAvailable';
  if (error.status === 429) return 'rateLimited';
  if (hasProblemCode(error, 'tutoring.encryption_unavailable')) return 'keyMissing';
  if (hasProblemCode(error, 'tutoring.home_disabled', 'tutoring.disabled')) return 'disabled';
  if (hasProblemCode(error, 'tutoring.home_request_exists')) return 'exists';
  if (hasProblemCode(error, 'tutoring.home_request_expired')) return 'expired';
  if (hasProblemCode(error, 'tutoring.home_times_busy')) return 'busy';
  if (hasProblemCode(error, 'tutoring.home_times_passed')) return 'timesPassed';
  if (hasProblemCode(error, 'tutoring.home_request_state')) return 'state';
  if (hasProblemCode(error, 'tutoring.home_not_finished')) return 'notFinished';
  return 'other';
}

/** A refusal that leaves the person nothing to do on this screen but go back (the request or tutor is gone for them). */
export const isGone = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 404;

/** The tutor's area is named from the tutor's own places when it is one of them. */
export function areaNameOf(areaId: string | undefined, places: readonly { area?: { id?: string; name?: Readonly<Record<string, string>> } | undefined }[] | undefined, nameOf: (name: Readonly<Record<string, string>> | undefined) => string): string {
  const place = (places ?? []).find((candidate) => candidate.area?.id === areaId);
  return place ? nameOf(place.area?.name) : '';
}
