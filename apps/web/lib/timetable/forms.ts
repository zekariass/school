/**
 * Form rules of the timetable dialogs. Each check returns an i18n key under `school.timetable.validation` or null. They mirror
 * the API's own limits so that a person sees a mistake next to the field; the API checks everything again and its messages
 * (409 and 400 problems) are shown as it sent them.
 */
import { isIsoDate } from "./week";
import type {
  BellPeriod,
  BellPeriodRequest,
  BellPeriodUpdate,
  EntryRequest,
  EntryTeacherRequest,
  OverrideRequest,
  PeriodKind,
  RequirementRequest,
  RoomRequest,
  RoomType,
} from "./queries";

export type FieldProblem =
  | "required"
  | "invalid"
  | "tooLong"
  | "order"
  | "taken"
  | "overlap"
  | "range"
  | "past"
  | "outsideYear"
  | "teachersMax"
  | "teachersDuplicate"
  | "teachersLead"
  | "substituteNeeded"
  | "roomNeeded"
  | null;

export const PERIOD_KINDS: readonly PeriodKind[] = ["LESSON", "BREAK", "LUNCH", "ASSEMBLY"];
export const ROOM_TYPES: readonly RoomType[] = ["CLASSROOM", "LAB", "LIBRARY", "HALL", "SPORTS", "OTHER"];
export const OVERRIDE_REASONS = ["ABSENCE", "EXAM", "EVENT", "OTHER"] as const;
export const OVERRIDE_TYPES = ["SUBSTITUTE", "CANCELLED", "ROOM_CHANGE"] as const;
export const MAX_TEACHERS = 4;
export const NAME_MAX = 100;
export const LABEL_MAX = 60;

const blank = (value: string | null | undefined): boolean => !value || value.trim() === "";

// --- bell periods ------------------------------------------------------------------------------------------

/** "08:00" or "08:00:00" as "08:00"; null when it is not a time of day. */
export function toHHmm(value: string): string | null {
  const m = /^([01]?\d|2[0-3]):([0-5]\d)(?::[0-5]\d)?$/.exec(value.trim());
  return m ? `${m[1]!.padStart(2, "0")}:${m[2]}` : null;
}

/** Minutes after midnight of a "HH:mm" time. */
export function minutesOf(value: string): number {
  const hhmm = toHHmm(value);
  if (!hhmm) return Number.NaN;
  return Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5));
}

export interface PeriodForm {
  periodNo: string;
  kind: PeriodKind;
  startsAt: string;
  endsAt: string;
  /** Language code to text. */
  labels: Record<string, string>;
}

/** A new period starts where the last one ends and takes the next number. */
export function emptyPeriodForm(existing: readonly BellPeriod[]): PeriodForm {
  const last = [...existing].sort((a, b) => a.endsAt.localeCompare(b.endsAt))[existing.length - 1];
  const next = existing.reduce((max, p) => Math.max(max, p.periodNo), 0) + 1;
  return { periodNo: String(Math.min(next, 20)), kind: "LESSON", startsAt: last ? last.endsAt.slice(0, 5) : "08:00", endsAt: "", labels: {} };
}

export function periodFormOf(period: BellPeriod): PeriodForm {
  return { periodNo: String(period.periodNo), kind: period.kind, startsAt: period.startsAt.slice(0, 5), endsAt: period.endsAt.slice(0, 5), labels: { ...period.labels } };
}

export type PeriodProblems = Record<"periodNo" | "startsAt" | "endsAt", FieldProblem>;

/** Number 1 to 20 and free, a start before the end, and no overlap with another period of the schedule. */
export function validatePeriod(form: PeriodForm, existing: readonly BellPeriod[], editingId?: string): PeriodProblems {
  const others = existing.filter((p) => p.id !== editingId);
  const no = Number(form.periodNo);
  const start = minutesOf(form.startsAt);
  const end = minutesOf(form.endsAt);
  const periodNo: FieldProblem = blank(form.periodNo)
    ? "required"
    : !Number.isInteger(no) || no < 1 || no > 20
      ? "range"
      : others.some((p) => p.periodNo === no)
        ? "taken"
        : null;
  const startsAt: FieldProblem = blank(form.startsAt) ? "required" : Number.isNaN(start) ? "invalid" : null;
  const endsAt: FieldProblem = blank(form.endsAt)
    ? "required"
    : Number.isNaN(end)
      ? "invalid"
      : !Number.isNaN(start) && end <= start
        ? "order"
        : !Number.isNaN(start) && others.some((p) => start < minutesOf(p.endsAt) && minutesOf(p.startsAt) < end)
          ? "overlap"
          : null;
  return { periodNo, startsAt, endsAt };
}

const cleanLabels = (labels: Readonly<Record<string, string>>): Record<string, string> =>
  Object.fromEntries(Object.entries(labels).map(([k, v]) => [k, v.trim().slice(0, LABEL_MAX)] as const).filter(([, v]) => v !== ""));

export function periodRequest(form: PeriodForm): BellPeriodRequest {
  return { periodNo: Number(form.periodNo), kind: form.kind, startsAt: toHHmm(form.startsAt) ?? form.startsAt, endsAt: toHHmm(form.endsAt) ?? form.endsAt, labels: cleanLabels(form.labels) };
}

export function periodUpdate(form: PeriodForm): BellPeriodUpdate {
  return periodRequest(form);
}

/** A bell schedule's name: required, at most 100 characters. */
export function validateName(value: string): FieldProblem {
  return blank(value) ? "required" : value.trim().length > NAME_MAX ? "tooLong" : null;
}

// --- rooms and requirements ----------------------------------------------------------------------------------

export function validateCapacity(value: string): FieldProblem {
  if (blank(value)) return null;
  const n = Number(value);
  return Number.isInteger(n) && n >= 1 && n <= 2000 ? null : "range";
}

export function roomRequest(form: { name: string; roomType: RoomType; capacity: string }): RoomRequest {
  return { name: form.name.trim(), roomType: form.roomType, ...(blank(form.capacity) ? {} : { capacity: Number(form.capacity) }) };
}

export interface RequirementForm {
  periodsPerWeek: string;
  maxPerDay: string;
  needsDouble: boolean;
  roomType: RoomType | "";
  teacherId: string;
}

export function validatePerWeek(value: string): FieldProblem {
  if (blank(value)) return "required";
  const n = Number(value);
  return Number.isInteger(n) && n >= 1 && n <= 20 ? null : "range";
}

export function validateMaxPerDay(value: string): FieldProblem {
  if (blank(value)) return "required";
  const n = Number(value);
  return Number.isInteger(n) && n >= 1 && n <= 8 ? null : "range";
}

export function requirementRequest(classId: string, subjectId: string, form: RequirementForm): RequirementRequest {
  return {
    classId,
    subjectId,
    periodsPerWeek: Number(form.periodsPerWeek),
    maxPerDay: Number(form.maxPerDay),
    needsDouble: form.needsDouble,
    ...(form.roomType ? { roomType: form.roomType } : {}),
    ...(form.teacherId ? { teacherId: form.teacherId } : {}),
  };
}

// --- lessons -------------------------------------------------------------------------------------------------

export interface TeacherRow {
  teacherId: string;
  role: "LEAD" | "CO";
}

/** At most four teachers, none twice, at most one lead; a row without a teacher is ignored. */
export function validateTeachers(rows: readonly TeacherRow[]): FieldProblem {
  const chosen = rows.filter((r) => r.teacherId !== "");
  if (chosen.length > MAX_TEACHERS) return "teachersMax";
  if (new Set(chosen.map((r) => r.teacherId)).size !== chosen.length) return "teachersDuplicate";
  if (chosen.filter((r) => r.role === "LEAD").length > 1) return "teachersLead";
  return null;
}

export interface EntryForm {
  classId: string;
  subjectId: string;
  weekday: number;
  periodId: string;
  roomId: string;
  teachers: TeacherRow[];
}

/** The API's request for a lesson: no room when none is chosen, and only the rows that name a teacher. */
export function entryRequest(form: EntryForm): EntryRequest {
  const teachers: EntryTeacherRequest[] = form.teachers.filter((r) => r.teacherId !== "").map((r) => ({ teacherId: r.teacherId, role: r.role }));
  return {
    classId: form.classId,
    subjectId: form.subjectId,
    weekday: form.weekday,
    periodId: form.periodId,
    ...(form.roomId ? { roomId: form.roomId } : {}),
    teachers,
  };
}

/** True when the form names everything the API needs to answer a check (class, subject, weekday and period). */
export const canCheck = (form: EntryForm): boolean =>
  form.classId !== "" && form.subjectId !== "" && form.periodId !== "" && form.weekday >= 1 && form.weekday <= 7 && validateTeachers(form.teachers) === null;

// --- publishing ----------------------------------------------------------------------------------------------

/** The effective date: a real date, today or later in the school's zone, inside the academic year. */
export function validateEffectiveFrom(value: string, today: string, year?: { startsOn: string; endsOn: string }): FieldProblem {
  if (blank(value)) return "required";
  if (!isIsoDate(value)) return "invalid";
  if (value < today) return "past";
  if (year && (value < year.startsOn || value > year.endsOn)) return "outsideYear";
  return null;
}

/** The first day a version can take effect: today, or the start of a year that has not begun. */
export function earliestEffective(today: string, year?: { startsOn: string }): string {
  return year && year.startsOn > today ? year.startsOn : today;
}

// --- overrides -----------------------------------------------------------------------------------------------

export interface OverrideForm {
  entryId: string;
  onDate: string;
  type: (typeof OVERRIDE_TYPES)[number];
  substituteTeacherId: string;
  roomId: string;
  reasonCode: (typeof OVERRIDE_REASONS)[number] | "";
}

export type OverrideProblems = Record<"entryId" | "onDate" | "substituteTeacherId" | "roomId", FieldProblem>;

export function validateOverride(form: OverrideForm, today: string): OverrideProblems {
  return {
    entryId: blank(form.entryId) ? "required" : null,
    onDate: blank(form.onDate) ? "required" : !isIsoDate(form.onDate) ? "invalid" : form.onDate < today ? "past" : null,
    substituteTeacherId: form.type === "SUBSTITUTE" && blank(form.substituteTeacherId) ? "substituteNeeded" : null,
    roomId: form.type === "ROOM_CHANGE" && blank(form.roomId) ? "roomNeeded" : null,
  };
}

/** Only what the chosen type uses is sent. */
export function overrideRequest(form: OverrideForm): OverrideRequest {
  return {
    entryId: form.entryId,
    onDate: form.onDate,
    type: form.type,
    ...(form.type === "SUBSTITUTE" ? { substituteTeacherId: form.substituteTeacherId } : {}),
    ...(form.type === "ROOM_CHANGE" ? { roomId: form.roomId } : {}),
    ...(form.reasonCode ? { reasonCode: form.reasonCode } : {}),
  };
}

/** True when a list of problems holds none. */
export const isClean = (problems: Record<string, FieldProblem>): boolean => Object.values(problems).every((p) => p === null);
