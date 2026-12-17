import { draftFromQuestion, emptyQuestion, questionRequest, type QuestionDraft, type Random } from "@/lib/quizzes/staff/question-form";
import type { BankQuestionDetail, BankQuestionRequest, BankRequest, BankVisibility, ComposeRequest, Draw } from "./types";

/** What the bank screens type and send. Pure. */
export const BANK_VISIBILITIES: readonly BankVisibility[] = ["PRIVATE", "SUBJECT_TEAM", "SCHOOL"];
export const DIFFICULTIES = [1, 2, 3, 4, 5] as const;
export const MAX_BANK_NAME = 200;
/** The API's limit for the CSV text of one import. */
export const MAX_CSV_CHARS = 200_000;

export interface BankState {
  name: string;
  visibility: BankVisibility;
  subjectId: string;
  gradeLevelId: string;
}

export const emptyBank = (): BankState => ({ name: "", visibility: "PRIVATE", subjectId: "", gradeLevelId: "" });

export type BankProblem = "nameRequired" | "nameTooLong" | "subjectRequired";

export function bankProblems(state: BankState): BankProblem[] {
  const out: BankProblem[] = [];
  if (!state.name.trim()) out.push("nameRequired");
  if (state.name.trim().length > MAX_BANK_NAME) out.push("nameTooLong");
  if (state.visibility === "SUBJECT_TEAM" && !state.subjectId) out.push("subjectRequired");
  return out;
}

export function bankRequest(state: BankState): BankRequest {
  return {
    name: state.name.trim(),
    visibility: state.visibility,
    ...(state.subjectId ? { subjectId: state.subjectId } : {}),
    ...(state.gradeLevelId ? { gradeLevelId: state.gradeLevelId } : {}),
  };
}

/** A bank question as it is edited: the quiz editor's draft (it holds the key) and what only a bank has. */
export interface BankQuestionState {
  draft: QuestionDraft;
  difficulty: string;
  language: string;
}

export const emptyBankQuestion = (): BankQuestionState => ({ draft: emptyQuestion(), difficulty: "", language: "" });

export function bankQuestionFrom(detail: BankQuestionDetail): BankQuestionState {
  const draft = draftFromQuestion({
    id: detail.id,
    type: detail.type,
    prompt: detail.prompt,
    options: detail.options,
    targets: detail.targets,
    points: detail.points,
    ...(detail.key ? { key: detail.key } : {}),
    ...(detail.explanation ? { explanation: detail.explanation } : {}),
  } as Parameters<typeof draftFromQuestion>[0]);
  return { draft, difficulty: detail.difficulty ? String(detail.difficulty) : "", language: detail.language ?? "" };
}

/** The question as the API takes it. Call only when the draft has no problem. */
export function bankQuestionRequest(state: BankQuestionState, random?: Random): BankQuestionRequest {
  // The bank gives the question its own id: the quiz editor's `id` is not part of a bank request.
  const body = questionRequest(state.draft, random);
  delete body.id;
  return {
    ...(body as BankQuestionRequest),
    ...(state.difficulty ? { difficulty: Number(state.difficulty) } : {}),
    ...(state.language ? { language: state.language } : {}),
  };
}

/** The codes an import line may be refused with (the API sends the line number and a code, never the cell). */
export const IMPORT_CODES = [
  "header_invalid",
  "too_many_rows",
  "file_malformed",
  "file_empty",
  "type_invalid",
  "prompt_invalid",
  "options_invalid",
  "answer_invalid",
  "points_invalid",
  "difficulty_invalid",
  "explanation_invalid",
  "language_invalid",
  "question_invalid",
] as const;
export type ImportCode = (typeof IMPORT_CODES)[number];

export const importCode = (code: string): ImportCode => ((IMPORT_CODES as readonly string[]).includes(code) ? (code as ImportCode) : "question_invalid");

/** An example file the teacher can start from (column names are the API's; the words in it are the person's language). */
export function exampleCsv(words: { question: string; first: string; second: string }): string {
  const cell = (text: string) => `"${text.replaceAll('"', '""')}"`;
  return [
    "type,prompt,options,targets,answer,points,difficulty,language,explanation",
    `SINGLE_CHOICE,${cell(words.question)},${cell(`${words.first}|${words.second}`)},,1,1,2,,`,
    `TRUE_FALSE,${cell(words.question)},,,true,1,1,,`,
    `NUMERIC,${cell(words.question)},,,3.5~0.1,2,3,,`,
  ].join("\n");
}

// --- composing a quiz from a bank ------------------------------------------------------------------------------------

export const MAX_PICKED = 100;
export const MAX_DRAW = 100;

export interface ComposeState {
  bankId: string;
  mode: "pick" | "draw";
  picked: string[];
  count: string;
  /** Empty: any difficulty. */
  difficulty: string;
  /** Empty: any type. */
  type: string;
  language: string;
}

export const emptyCompose = (): ComposeState => ({ bankId: "", mode: "pick", picked: [], count: "5", difficulty: "", type: "", language: "" });

export type ComposeProblem = "bankRequired" | "nothingPicked" | "tooManyPicked" | "countInvalid";

export function composeProblems(state: ComposeState): ComposeProblem[] {
  if (!state.bankId) return ["bankRequired"];
  if (state.mode === "pick") return state.picked.length === 0 ? ["nothingPicked"] : state.picked.length > MAX_PICKED ? ["tooManyPicked"] : [];
  return /^\d+$/.test(state.count.trim()) && Number(state.count) >= 1 && Number(state.count) <= MAX_DRAW ? [] : ["countInvalid"];
}

/** Picked questions, or a draw at random from the bank. Call only without problems. */
export function composeRequest(state: ComposeState): ComposeRequest {
  if (state.mode === "pick") return { questionIds: [...state.picked] };
  const draw: Draw = { bankId: state.bankId, count: Number(state.count) };
  if (state.difficulty) draw.difficulties = [Number(state.difficulty)];
  if (state.type) draw.types = [state.type as NonNullable<Draw["types"]>[number]];
  if (state.language) draw.language = state.language;
  return { draws: [draw] };
}
