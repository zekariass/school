/**
 * Pure rules of the tutor's directory settings (M26): delivery, learners and rate; the places; the weekly pattern; the
 * curriculum link of a subject. The API validates everything again. Nothing names a country, currency or time zone: the
 * callers pass what the API sent.
 */
import { minorToInput, parseMoney } from "@/lib/fees/money";
import type { AgeGroup, AvailabilityView, LocationView, RateUnit, SettingsView } from "@/lib/tutor-directory/types";
import { clockTime, localName } from "@/lib/tutor-directory/view";
import type { TutorDirectorySettingsUpdate, TutorLocationEntry, TutorSubject, TutorSubjectDetails } from "./types";

export const TEACHING_LIMITS = { radiusKm: 200, rateMinor: 1_000_000_000, places: 5, neighbourhood: 80, slots: 28 } as const;

// --- delivery, learners and rate -----------------------------------------------------------------------------------

export interface SettingsDraft {
  online: boolean;
  inPerson: boolean;
  radius: string;
  ageGroups: AgeGroup[];
  amount: string;
  unit: RateUnit | "";
  accepting: boolean;
}

export function settingsDraft(settings: SettingsView | undefined): SettingsDraft {
  const rate = settings?.rate;
  return {
    online: settings?.teachesOnline ?? false,
    inPerson: settings?.teachesInPerson ?? false,
    radius: settings?.serviceRadiusKm ? String(settings.serviceRadiusKm) : "",
    ageGroups: [...(settings?.ageGroups ?? [])],
    amount: rate?.fromMinor !== undefined && rate.currencyCode ? minorToInput(rate.fromMinor, rate.currencyCode) : "",
    unit: rate?.unit ?? "",
    accepting: settings?.acceptingLearners ?? false,
  };
}

export interface SettingsProblems {
  delivery?: "deliveryRequired";
  radius?: "radiusInvalid";
  amount?: "rateInvalid";
  unit?: "rateUnitMissing";
}

/** `currency` is the saved rate's, else the tutor's country's; without one the rate cannot be entered. */
export function settingsProblems(draft: SettingsDraft, currency: string | undefined): SettingsProblems {
  const problems: SettingsProblems = {};
  if (!draft.online && !draft.inPerson) problems.delivery = "deliveryRequired";
  const radius = draft.radius.trim();
  if (draft.inPerson && radius && !(/^[0-9]+$/.test(radius) && Number(radius) >= 1 && Number(radius) <= TEACHING_LIMITS.radiusKm)) {
    problems.radius = "radiusInvalid";
  }
  if (currency && draft.amount.trim()) {
    const minor = parseMoney(draft.amount, currency);
    if (minor === null || minor > TEACHING_LIMITS.rateMinor) problems.amount = "rateInvalid";
    if (!draft.unit) problems.unit = "rateUnitMissing";
  }
  return problems;
}

/** Only what changed: the API keeps what is absent. An empty amount takes the rate away. */
export function settingsPatch(draft: SettingsDraft, saved: SettingsDraft, currency: string | undefined): TutorDirectorySettingsUpdate {
  const patch: TutorDirectorySettingsUpdate = {};
  if (draft.online !== saved.online) patch.teachesOnline = draft.online;
  if (draft.inPerson !== saved.inPerson) patch.teachesInPerson = draft.inPerson;
  if (draft.accepting !== saved.accepting) patch.acceptingLearners = draft.accepting;
  const radius = draft.radius.trim();
  if (radius !== saved.radius) {
    if (!radius) patch.clearServiceRadius = true;
    else patch.serviceRadiusKm = Number(radius);
  }
  if ([...draft.ageGroups].sort().join() !== [...saved.ageGroups].sort().join()) {
    if (draft.ageGroups.length === 0) patch.clearAgeGroups = true;
    else patch.ageGroups = draft.ageGroups;
  }
  const amount = draft.amount.trim();
  if (amount !== saved.amount || draft.unit !== saved.unit) {
    if (!amount) {
      if (saved.amount) patch.clearRate = true;
    } else if (currency && draft.unit) {
      const minor = parseMoney(amount, currency);
      if (minor !== null) {
        patch.rateFromMinor = minor;
        patch.rateUnit = draft.unit;
        patch.currencyCode = currency;
      }
    }
  }
  return patch;
}

// --- places --------------------------------------------------------------------------------------------------------

export interface PlaceDraft {
  areaId: string;
  label: string;
  neighbourhood: string;
  primary: boolean;
}

export function placesDraft(locations: readonly LocationView[] | undefined, locale: string): PlaceDraft[] {
  return (locations ?? []).flatMap((location) => {
    const area = location.area;
    if (!area?.id) return [];
    const label = [area, ...(location.parents ?? [])].map((a) => localName(a.name, locale)).filter(Boolean).join(", ");
    return [{ areaId: area.id, label, neighbourhood: location.neighbourhood ?? "", primary: location.primary ?? false }];
  });
}

export type PlaceProblem = "tooMany" | "duplicate";

/** `names` run from the top level down to the chosen area; the label reads nearest first. */
export function addPlace(list: readonly PlaceDraft[], areaId: string, names: readonly string[]): { list: PlaceDraft[]; problem?: PlaceProblem } {
  if (list.some((p) => p.areaId === areaId)) return { list: [...list], problem: "duplicate" };
  if (list.length >= TEACHING_LIMITS.places) return { list: [...list], problem: "tooMany" };
  return { list: [...list, { areaId, label: [...names].reverse().join(", "), neighbourhood: "", primary: list.length === 0 }] };
}

export function removePlace(list: readonly PlaceDraft[], areaId: string): PlaceDraft[] {
  const rest = list.filter((p) => p.areaId !== areaId);
  if (rest.length > 0 && !rest.some((p) => p.primary)) return rest.map((p, i) => ({ ...p, primary: i === 0 }));
  return rest;
}

export function makePrimary(list: readonly PlaceDraft[], areaId: string): PlaceDraft[] {
  return list.map((p) => ({ ...p, primary: p.areaId === areaId }));
}

export function neighbourhoodTooLong(place: PlaceDraft): boolean {
  return [...place.neighbourhood.trim()].length > TEACHING_LIMITS.neighbourhood;
}

export function placesBody(list: readonly PlaceDraft[]): TutorLocationEntry[] {
  return list.map((p) => ({ areaId: p.areaId, primary: p.primary, ...(p.neighbourhood.trim() ? { neighbourhood: p.neighbourhood.trim() } : {}) }));
}

// --- weekly pattern ------------------------------------------------------------------------------------------------

export interface SlotDraft {
  key: string;
  day: number;
  start: string;
  end: string;
  /** The zone this window is in; absent only while neither the API's windows nor the country said one. */
  timeZone: string | undefined;
  active: boolean;
}

export function slotsDraft(slots: readonly AvailabilityView[] | undefined): SlotDraft[] {
  return (slots ?? []).map((s, i) => ({
    key: s.id ?? `slot-${i}`,
    day: s.dayOfWeek ?? 1,
    start: clockTime(s.startTime),
    end: clockTime(s.endTime),
    timeZone: s.timeZone,
    active: s.active ?? true,
  }));
}

export type SlotProblem = "timesRequired" | "endNotAfterStart" | "overlap";

/** One problem per window that has one: both times, the end after the start, no overlap within a day. */
export function slotProblems(list: readonly SlotDraft[]): Record<string, SlotProblem> {
  const problems: Record<string, SlotProblem> = {};
  for (const slot of list) {
    if (!slot.start || !slot.end) problems[slot.key] = "timesRequired";
    else if (slot.end <= slot.start) problems[slot.key] = "endNotAfterStart";
  }
  const sorted = list.filter((s) => !problems[s.key]).sort((a, b) => a.day - b.day || a.start.localeCompare(b.start));
  for (let i = 1; i < sorted.length; i++) {
    const before = sorted[i - 1]!;
    const slot = sorted[i]!;
    if (before.day === slot.day && slot.start < before.end) problems[slot.key] = "overlap";
  }
  return problems;
}

export function slotsBody(list: readonly SlotDraft[]) {
  return list.map((s) => ({ dayOfWeek: s.day, startTime: s.start, endTime: s.end, active: s.active, ...(s.timeZone ? { timeZone: s.timeZone } : {}) }));
}

// --- the curriculum link of a subject ------------------------------------------------------------------------------

export interface LinkDraft {
  subject: string;
  from: string;
  to: string;
}

export function linkDraft(subject: TutorSubject): LinkDraft {
  return { subject: subject.curriculumSubjectId ?? "", from: subject.levelFromId ?? "", to: subject.levelToId ?? "" };
}

export function sameLink(a: LinkDraft, b: LinkDraft): boolean {
  return a.subject === b.subject && a.from === b.from && a.to === b.to;
}

/**
 * The requests that turn the saved link into the chosen one. The API keeps whatever a request leaves out, so taking one
 * level away needs the link cleared first and set again. Null when that would lose a choice that is no longer offered
 * (setting it again would be refused): the tutor removes the whole link instead.
 */
export function linkRequests(draft: LinkDraft, saved: LinkDraft, offered: (id: string) => boolean): TutorSubjectDetails[] | null {
  if (sameLink(draft, saved)) return [];
  if (!draft.subject) return [{ clearCurriculum: true }];
  const body: TutorSubjectDetails = {
    curriculumSubjectId: draft.subject,
    ...(draft.from ? { levelFromId: draft.from } : {}),
    ...(draft.from && draft.to ? { levelToId: draft.to } : {}),
  };
  const dropsALevel = (!!saved.from && !draft.from) || (!!saved.to && !draft.to);
  if (!dropsALevel) return [body];
  if (![draft.subject, draft.from, draft.to].filter(Boolean).every(offered)) return null;
  return [{ clearCurriculum: true }, body];
}
