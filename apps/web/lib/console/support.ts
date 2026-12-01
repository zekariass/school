/**
 * Pure rules of the support view and the lock dialogs: the reason and note limits the API enforces, the countdown to the
 * end of a time-boxed view, and the oversight list's filters. The clock is always an argument.
 */
import { localToInstant } from "@/lib/feed/schedule";
import { isUuid } from "./audit-filters";
import type { OversightFilters } from "./platform-admin";

/** A support view needs a reason of 10 to 500 characters; a lock note is optional and at most 500. */
export const REASON_MIN = 10;
export const REASON_MAX = 500;
export const NOTE_MAX = 500;

export type TextProblem = "short" | "long";

/** The mandatory reason of a support view (measured after trimming, like the API's cleaning). */
export function reasonProblem(text: string): TextProblem | null {
  const length = text.trim().length;
  if (length < REASON_MIN) return "short";
  return length > REASON_MAX ? "long" : null;
}

/** The optional lock note: empty is fine. */
export function noteProblem(text: string): "long" | null {
  return text.trim().length > NOTE_MAX ? "long" : null;
}

/** Whole seconds until `expiresAt` (rounded up so the last second still shows), never below 0; an unreadable instant counts as ended. */
export function secondsLeft(expiresAt: string, nowMs: number): number {
  const end = Date.parse(expiresAt);
  if (Number.isNaN(end)) return 0;
  return Math.max(0, Math.ceil((end - nowMs) / 1000));
}

export function hasEnded(expiresAt: string, nowMs: number): boolean {
  return secondsLeft(expiresAt, nowMs) === 0;
}

/** "29:41", or "1:00:00" for an hour or more. */
export function formatCountdown(seconds: number): string {
  const total = Math.max(0, Math.floor(seconds));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const two = (n: number) => String(n).padStart(2, "0");
  return h > 0 ? `${h}:${two(m)}:${two(s)}` : `${two(m)}:${two(s)}`;
}

/** The last minute is the warning stretch. */
export function isEnding(seconds: number): boolean {
  return seconds > 0 && seconds <= 60;
}

export interface OversightDraft {
  agentId: string;
  targetUserId: string;
  fromLocal: string;
  toLocal: string;
}

export const EMPTY_OVERSIGHT: OversightDraft = { agentId: "", targetUserId: "", fromLocal: "", toLocal: "" };

export type OversightProblems = Partial<Record<keyof OversightDraft, "uuid" | "time" | "range">>;

export type OversightResult = { ok: true; filters: OversightFilters } | { ok: false; problems: OversightProblems };

/** The oversight filters from the form; times are read on the wall clock of `timeZone` (the display zone). */
export function oversightFromDraft(draft: OversightDraft, timeZone: string): OversightResult {
  const problems: OversightProblems = {};
  const filters: OversightFilters = {};
  for (const field of ["agentId", "targetUserId"] as const) {
    const value = draft[field].trim();
    if (!value) continue;
    if (isUuid(value)) filters[field] = value.toLowerCase();
    else problems[field] = "uuid";
  }
  for (const [field, target] of [["fromLocal", "from"], ["toLocal", "to"]] as const) {
    if (!draft[field]) continue;
    const instant = localToInstant(draft[field], timeZone);
    if (instant) filters[target] = instant.toISOString();
    else problems[field] = "time";
  }
  if (filters.from && filters.to && filters.from > filters.to) problems.toLocal = "range";
  return Object.keys(problems).length ? { ok: false, problems } : { ok: true, filters };
}
