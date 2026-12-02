import type { Objective, Texts } from "./types";

/** A text kept per language: the viewer's language, else English, else the first the API sent. Never a list of languages in code. */
export function pickText(map: Texts | undefined, locale: string): string {
  if (!map) return "";
  const base = locale.split("-")[0] ?? locale;
  return map[locale] ?? map[base] ?? map.en ?? Object.values(map)[0] ?? "";
}

/** The languages a text map has, in the order the API sent them. */
export function languagesOf(...maps: (Texts | undefined)[]): string[] {
  const out: string[] = [];
  for (const map of maps) for (const code of Object.keys(map ?? {})) if (!out.includes(code)) out.push(code);
  return out;
}

/** What the API gets: trimmed, a language without text left out. */
export function compactTexts(values: Texts): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [code, text] of Object.entries(values)) {
    const trimmed = text.trim();
    if (trimmed) out[code] = trimmed;
  }
  return out;
}

/** The API wants at least one language and, for each, a text within `max` characters. Returns a message key or null. */
export function textsProblem(values: Texts, max: number): "required" | "tooLong" | null {
  const compact = compactTexts(values);
  if (Object.keys(compact).length === 0) return "required";
  for (const text of Object.values(compact)) if ([...text].length > max) return "tooLong";
  return null;
}

/** "CODE text" for a list row: the code (when there is one) and the description in the viewer's language. */
export function objectiveLine(objective: Pick<Objective, "code" | "description">, locale: string): { code: string; text: string } {
  return { code: objective.code ?? "", text: pickText(objective.description, locale) };
}

/** A whole number from a text field: empty is `undefined`, anything else that is not a whole number is `NaN`. */
export function parseWholeNumber(text: string): number | undefined {
  const trimmed = text.trim();
  if (trimmed === "") return undefined;
  return /^-?\d{1,6}$/.test(trimmed) ? Number(trimmed) : Number.NaN;
}
