import { instantToLocal, localToInstant } from "@/lib/feed/schedule";
import { numberText, parseDecimal } from "../number";
import type { AnswersRelease, QuizCreate, QuizDetail, QuizUpdate, ScoringPolicy } from "./types";

/** The settings of a quiz as the form holds them. Times are wall-clock values (`datetime-local`) in the school's zone. Pure. */
export interface QuizSettingsState {
  title: string;
  instructions: string;
  subjectId: string;
  academicPeriodId: string;
  weight: string;
  timeLimit: string;
  attempts: string;
  shuffleQuestions: boolean;
  shuffleOptions: boolean;
  scoringPolicy: ScoringPolicy;
  answersRelease: AnswersRelease;
  opensAt: string;
  closesAt: string;
}

export const SCORING_POLICIES: readonly ScoringPolicy[] = ["BEST", "LAST", "FIRST"];
export const ANSWER_RELEASES: readonly AnswersRelease[] = ["NEVER", "MANUAL", "AT_CLOSE"];
export const MAX_TITLE = 200;
export const MAX_INSTRUCTIONS = 4000;

export type SettingsProblem =
  | "titleRequired"
  | "titleTooLong"
  | "instructionsTooLong"
  | "weightInvalid"
  | "timeLimitInvalid"
  | "attemptsInvalid"
  | "opensInvalid"
  | "closesInvalid"
  | "windowOrder";

export function emptySettings(subjectId = "", academicPeriodId = ""): QuizSettingsState {
  return {
    title: "",
    instructions: "",
    subjectId,
    academicPeriodId,
    weight: "",
    timeLimit: "",
    attempts: "1",
    shuffleQuestions: false,
    shuffleOptions: false,
    scoringPolicy: "BEST",
    answersRelease: "MANUAL",
    opensAt: "",
    closesAt: "",
  };
}

export function settingsFrom(quiz: QuizDetail): QuizSettingsState {
  const local = (instant: string | undefined) => (instant ? (instantToLocal(instant, quiz.timeZone) ?? "") : "");
  return {
    title: quiz.title,
    instructions: quiz.instructions ?? "",
    subjectId: quiz.subjectId ?? "",
    academicPeriodId: quiz.academicPeriodId ?? "",
    weight: numberText(quiz.weight),
    timeLimit: numberText(quiz.timeLimitMinutes),
    attempts: String(quiz.attemptsAllowed),
    shuffleQuestions: quiz.shuffleQuestions,
    shuffleOptions: quiz.shuffleOptions,
    scoringPolicy: quiz.scoringPolicy,
    answersRelease: quiz.answersRelease,
    opensAt: local(quiz.opensAt),
    closesAt: local(quiz.closesAt),
  };
}

const whole = (text: string, min: number, max: number): boolean => /^\d+$/.test(text.trim()) && Number(text) >= min && Number(text) <= max;

export function settingsProblems(state: QuizSettingsState, timeZone: string): SettingsProblem[] {
  const out: SettingsProblem[] = [];
  if (!state.title.trim()) out.push("titleRequired");
  if (state.title.trim().length > MAX_TITLE) out.push("titleTooLong");
  if (state.instructions.length > MAX_INSTRUCTIONS) out.push("instructionsTooLong");
  if (state.weight.trim()) {
    const weight = parseDecimal(state.weight, 2);
    if (weight === null || weight < 0 || weight > 100) out.push("weightInvalid");
  }
  if (state.timeLimit.trim() && !whole(state.timeLimit, 1, 480)) out.push("timeLimitInvalid");
  if (!whole(state.attempts, 1, 10)) out.push("attemptsInvalid");
  const opens = state.opensAt ? localToInstant(state.opensAt, timeZone) : null;
  const closes = state.closesAt ? localToInstant(state.closesAt, timeZone) : null;
  if (state.opensAt && !opens) out.push("opensInvalid");
  if (state.closesAt && !closes) out.push("closesInvalid");
  if (opens && closes && closes.getTime() <= opens.getTime()) out.push("windowOrder");
  return out;
}

const instant = (local: string, timeZone: string): string | undefined => (local ? localToInstant(local, timeZone)?.toISOString() : undefined);

/** The body of a new quiz. Call only without problems. */
export function createBody(state: QuizSettingsState, timeZone: string): QuizCreate {
  const body: QuizCreate = {
    title: state.title.trim(),
    attemptsAllowed: Number(state.attempts),
    shuffleQuestions: state.shuffleQuestions,
    shuffleOptions: state.shuffleOptions,
    scoringPolicy: state.scoringPolicy,
    answersRelease: state.answersRelease,
  };
  if (state.instructions.trim()) body.instructions = state.instructions.trim();
  if (state.subjectId) body.subjectId = state.subjectId;
  if (state.academicPeriodId) body.academicPeriodId = state.academicPeriodId;
  if (state.weight.trim()) body.weight = parseDecimal(state.weight, 2)!;
  if (state.timeLimit.trim()) body.timeLimitMinutes = Number(state.timeLimit);
  const opens = instant(state.opensAt, timeZone);
  const closes = instant(state.closesAt, timeZone);
  if (opens) body.opensAt = opens;
  if (closes) body.closesAt = closes;
  return body;
}

/** Only what changed (the API keeps what is absent, and clears a limit or a time only when told to). */
export function updateBody(state: QuizSettingsState, quiz: QuizDetail): QuizUpdate {
  const before = settingsFrom(quiz);
  const changed = (field: keyof QuizSettingsState) => state[field] !== before[field];
  const body: QuizUpdate = {};
  if (changed("title")) body.title = state.title.trim();
  if (changed("instructions")) body.instructions = state.instructions.trim();
  if (changed("academicPeriodId") && state.academicPeriodId) body.academicPeriodId = state.academicPeriodId;
  if (changed("weight")) body.weight = state.weight.trim() ? parseDecimal(state.weight, 2)! : 0;
  if (changed("timeLimit")) {
    if (state.timeLimit.trim()) body.timeLimitMinutes = Number(state.timeLimit);
    else body.clearTimeLimit = true;
  }
  if (changed("attempts")) body.attemptsAllowed = Number(state.attempts);
  if (changed("shuffleQuestions")) body.shuffleQuestions = state.shuffleQuestions;
  if (changed("shuffleOptions")) body.shuffleOptions = state.shuffleOptions;
  if (changed("scoringPolicy")) body.scoringPolicy = state.scoringPolicy;
  if (changed("answersRelease")) body.answersRelease = state.answersRelease;
  if (changed("opensAt")) {
    const opens = instant(state.opensAt, quiz.timeZone);
    if (opens) body.opensAt = opens;
    else body.clearOpensAt = true;
  }
  if (changed("closesAt")) {
    const closes = instant(state.closesAt, quiz.timeZone);
    if (closes) body.closesAt = closes;
    else body.clearClosesAt = true;
  }
  return body;
}

export const hasChanges = (body: QuizUpdate): boolean => Object.keys(body).length > 0;
