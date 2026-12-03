import { numberText, parseDecimal } from "../number";
import type { QuestionType, QuizOption } from "../types";
import type { AnswerKey, QuestionRequest, QuizQuestion } from "./types";

/**
 * The questions of a quiz as the teacher writes them, in component state only (they hold the answer keys). Pure.
 * Ids of options, items and targets are random: they carry no order and no pairing.
 */
export interface QuestionDraft {
  /** For the screen only. */
  uid: string;
  /** The stored question this one is (its objectives stay with it). */
  id?: string;
  type: QuestionType;
  prompt: string;
  points: string;
  explanation: string;
  /** Choices; the items to match; or, for an ordering, the items in their correct order. */
  options: QuizOption[];
  /** What the items of a matching are matched with. */
  targets: QuizOption[];
  correct: string[];
  truth: boolean | null;
  /** Accepted short answers, one per line. */
  accepted: string;
  caseSensitive: boolean;
  number: string;
  tolerance: string;
  /** Item id to target id. */
  matches: Record<string, string>;
}

export const MAX_QUESTIONS = 100;
export const MAX_OPTIONS = 10;
export const MAX_ACCEPTED = 20;
export const MAX_ACCEPTED_LENGTH = 200;
export const MAX_OPTION_TEXT = 500;
export const MAX_PROMPT = 4000;

export type Random = () => number;

const secureRandom: Random = () => {
  const word = new Uint32Array(1);
  globalThis.crypto.getRandomValues(word);
  return word[0]! / 2 ** 32;
};

const ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";

export function randomId(random: Random = secureRandom): string {
  let out = "";
  for (let i = 0; i < 10; i++) out += ID_ALPHABET[Math.floor(random() * ID_ALPHABET.length)];
  return out;
}

export function shuffled<T>(items: readonly T[], random: Random = secureRandom): T[] {
  const out = [...items];
  for (let i = out.length - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1));
    [out[i], out[j]] = [out[j]!, out[i]!];
  }
  return out;
}

export const newOption = (): QuizOption => ({ id: randomId(), text: "" });

const usesOptions = (type: QuestionType) => type === "SINGLE_CHOICE" || type === "MULTI_CHOICE" || type === "ORDERING" || type === "MATCHING";

export function emptyQuestion(type: QuestionType = "SINGLE_CHOICE"): QuestionDraft {
  return {
    uid: randomId(),
    type,
    prompt: "",
    points: "1",
    explanation: "",
    options: usesOptions(type) ? [newOption(), newOption()] : [],
    targets: type === "MATCHING" ? [newOption(), newOption()] : [],
    correct: [],
    truth: null,
    accepted: "",
    caseSensitive: false,
    number: "",
    tolerance: "",
    matches: {},
  };
}

/** Another kind of question keeps the words (prompt, points, explanation, choices) and starts its key again. */
export function changeType(draft: QuestionDraft, type: QuestionType): QuestionDraft {
  if (type === draft.type) return draft;
  const fresh = emptyQuestion(type);
  return {
    ...fresh,
    uid: draft.uid,
    id: draft.id,
    prompt: draft.prompt,
    points: draft.points,
    explanation: draft.explanation,
    options: usesOptions(type) && draft.options.length >= 2 ? draft.options : fresh.options,
  };
}

/** Removes a choice (or item) and everything of the key that pointed at it. */
export function removeOption(draft: QuestionDraft, optionId: string): QuestionDraft {
  const matches = { ...draft.matches };
  delete matches[optionId];
  return { ...draft, options: draft.options.filter((o) => o.id !== optionId), correct: draft.correct.filter((id) => id !== optionId), matches };
}

export function removeTarget(draft: QuestionDraft, targetId: string): QuestionDraft {
  const matches = Object.fromEntries(Object.entries(draft.matches).filter(([, right]) => right !== targetId));
  return { ...draft, targets: draft.targets.filter((o) => o.id !== targetId), matches };
}

export function draftFromQuestion(question: QuizQuestion): QuestionDraft {
  const key: AnswerKey = question.key ?? {};
  const base = emptyQuestion(question.type);
  let options = question.options.map((o) => ({ ...o }));
  // An ordering is edited in its correct order, which is the key's.
  const order = key.order;
  if (question.type === "ORDERING" && order) {
    const byId = new Map(options.map((o) => [o.id, o]));
    options = [...order.flatMap((id) => (byId.has(id) ? [byId.get(id)!] : [])), ...options.filter((o) => !order.includes(o.id))];
  }
  return {
    ...base,
    id: question.id,
    prompt: question.prompt,
    points: String(question.points),
    explanation: question.explanation ?? "",
    options,
    targets: question.targets.map((o) => ({ ...o })),
    correct: question.type === "SINGLE_CHOICE" ? (key.optionId ? [key.optionId] : []) : [...(key.optionIds ?? [])],
    truth: key.value ?? null,
    accepted: (key.acceptedAnswers ?? []).join("\n"),
    caseSensitive: key.caseSensitive === true,
    number: numberText(key.number),
    tolerance: key.tolerance ? String(key.tolerance) : "",
    matches: Object.fromEntries((key.pairs ?? []).map((p) => [p.leftId, p.rightId])),
  };
}

export const acceptedLines = (text: string): string[] =>
  text
    .split("\n")
    .map((line) => line.trim())
    .filter(Boolean);

export type QuestionProblem =
  | "promptRequired"
  | "promptTooLong"
  | "explanationTooLong"
  | "pointsInvalid"
  | "optionsTooFew"
  | "optionRequired"
  | "optionTooLong"
  | "correctMissing"
  | "truthMissing"
  | "acceptedMissing"
  | "acceptedTooMany"
  | "acceptedTooLong"
  | "numberInvalid"
  | "toleranceInvalid"
  | "targetsTooFew"
  | "matchMissing";

export function questionProblems(d: QuestionDraft): QuestionProblem[] {
  const out: QuestionProblem[] = [];
  if (!d.prompt.trim()) out.push("promptRequired");
  if (d.prompt.length > MAX_PROMPT) out.push("promptTooLong");
  if (d.explanation.length > MAX_PROMPT) out.push("explanationTooLong");
  const points = parseDecimal(d.points, 2);
  if (points === null || points < 0.01 || points > 1000) out.push("pointsInvalid");
  if (usesOptions(d.type)) {
    const all = d.type === "MATCHING" ? [...d.options, ...d.targets] : d.options;
    if (d.options.length < 2) out.push("optionsTooFew");
    if (all.some((o) => !o.text.trim())) out.push("optionRequired");
    if (all.some((o) => o.text.length > MAX_OPTION_TEXT)) out.push("optionTooLong");
  }
  switch (d.type) {
    case "SINGLE_CHOICE":
      if (d.correct.filter((id) => d.options.some((o) => o.id === id)).length !== 1) out.push("correctMissing");
      break;
    case "MULTI_CHOICE":
      if (!d.correct.some((id) => d.options.some((o) => o.id === id))) out.push("correctMissing");
      break;
    case "TRUE_FALSE":
      if (d.truth === null) out.push("truthMissing");
      break;
    case "SHORT_TEXT": {
      const lines = acceptedLines(d.accepted);
      if (lines.length === 0) out.push("acceptedMissing");
      if (lines.length > MAX_ACCEPTED) out.push("acceptedTooMany");
      if (lines.some((l) => l.length > MAX_ACCEPTED_LENGTH)) out.push("acceptedTooLong");
      break;
    }
    case "NUMERIC": {
      if (parseDecimal(d.number, 6) === null) out.push("numberInvalid");
      if (d.tolerance.trim()) {
        const tolerance = parseDecimal(d.tolerance, 6);
        if (tolerance === null || tolerance < 0) out.push("toleranceInvalid");
      }
      break;
    }
    case "MATCHING":
      if (d.targets.length < d.options.length) out.push("targetsTooFew");
      if (d.options.some((o) => !d.targets.some((t) => t.id === d.matches[o.id]))) out.push("matchMissing");
      break;
    case "ESSAY":
    case "ORDERING":
      break;
  }
  return out;
}

const clean = (options: readonly QuizOption[]): QuizOption[] => options.map((o) => ({ id: o.id, text: o.text.trim() }));

/** One question as the API takes it. Call only without problems. */
export function questionRequest(d: QuestionDraft, random: Random = secureRandom): QuestionRequest {
  const body: QuestionRequest = { type: d.type, prompt: d.prompt.trim(), points: parseDecimal(d.points, 2)! };
  if (d.id) body.id = d.id;
  if (d.explanation.trim()) body.explanation = d.explanation.trim();
  switch (d.type) {
    case "SINGLE_CHOICE":
      body.options = clean(d.options);
      body.key = { optionId: d.correct.find((id) => d.options.some((o) => o.id === id))! };
      break;
    case "MULTI_CHOICE":
      body.options = clean(d.options);
      body.key = { optionIds: d.options.filter((o) => d.correct.includes(o.id)).map((o) => o.id) };
      break;
    case "TRUE_FALSE":
      body.key = { value: d.truth! };
      break;
    case "SHORT_TEXT":
      body.key = { acceptedAnswers: acceptedLines(d.accepted), caseSensitive: d.caseSensitive };
      break;
    case "NUMERIC":
      body.key = { number: parseDecimal(d.number, 6)!, ...(d.tolerance.trim() ? { tolerance: parseDecimal(d.tolerance, 6)! } : {}) };
      break;
    case "ORDERING": {
      // New random ids each time, and the items sent in a random order: only the key says the order.
      const items = clean(d.options).map((o) => ({ id: randomId(random), text: o.text }));
      body.options = shuffled(items, random);
      body.key = { order: items.map((o) => o.id) };
      break;
    }
    case "MATCHING": {
      const lefts = new Map(d.options.map((o) => [o.id, randomId(random)]));
      const rights = new Map(d.targets.map((o) => [o.id, randomId(random)]));
      body.options = clean(d.options).map((o) => ({ id: lefts.get(o.id)!, text: o.text }));
      body.targets = shuffled(
        clean(d.targets).map((o) => ({ id: rights.get(o.id)!, text: o.text })),
        random,
      );
      body.key = { pairs: d.options.map((o) => ({ leftId: lefts.get(o.id)!, rightId: rights.get(d.matches[o.id]!)! })) };
      break;
    }
    case "ESSAY":
      break;
  }
  return body;
}
