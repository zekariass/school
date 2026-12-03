/**
 * A plan's content under its template. The template is data from the API (an ordered list of sections with a type, whether a
 * submission needs it, a length limit and a heading per language): nothing here knows any format. The form keeps what was
 * typed as it was typed; `toContent` makes what the API takes. Pure.
 */
import { ApiRequestError } from "@/lib/api-error";
import { LIMITS, type TemplateField } from "./types";

export interface ActivityRow {
  /** A key for the list on screen only; never sent. */
  key: number;
  description: string;
  /** As typed: empty means no time given. */
  minutes: string;
}

export interface ContentState {
  texts: Record<string, string>;
  activities: Record<string, ActivityRow[]>;
}

export type Content = Record<string, unknown>;

export interface ContentActivity {
  description: string;
  minutes?: number;
}

let rowKey = 0;
export const newRow = (description = "", minutes = ""): ActivityRow => ({ key: ++rowKey, description, minutes });

/** The activities a stored value holds (a value of another shape holds none). */
export function activitiesOf(value: unknown): ContentActivity[] {
  if (!Array.isArray(value)) return [];
  const out: ContentActivity[] = [];
  for (const row of value) {
    if (typeof row !== "object" || row === null) continue;
    const { description, minutes } = row as { description?: unknown; minutes?: unknown };
    if (typeof description !== "string") continue;
    out.push(typeof minutes === "number" ? { description, minutes } : { description });
  }
  return out;
}

export const textOf = (value: unknown): string => (typeof value === "string" ? value : "");

/** The total of the minutes given (rows without a time count nothing). */
export function totalMinutes(rows: readonly { minutes?: number }[]): number {
  return rows.reduce((sum, row) => sum + (row.minutes ?? 0), 0);
}

export function formFromContent(fields: readonly TemplateField[], content: Content): ContentState {
  const state: ContentState = { texts: {}, activities: {} };
  for (const field of fields) {
    if (field.type === "ACTIVITIES") {
      state.activities[field.key] = activitiesOf(content[field.key]).map((a) => newRow(a.description, a.minutes === undefined ? "" : String(a.minutes)));
    } else {
      state.texts[field.key] = textOf(content[field.key]);
    }
  }
  return state;
}

const emptyRow = (row: ActivityRow) => row.description.trim() === "" && row.minutes.trim() === "";

/** What the API takes: the template's sections in its order, empty ones left out, rows with nothing in them dropped. */
export function toContent(fields: readonly TemplateField[], state: ContentState): Content {
  const out: Content = {};
  for (const field of fields) {
    if (field.type === "ACTIVITIES") {
      const rows = (state.activities[field.key] ?? [])
        .filter((row) => !emptyRow(row))
        .map((row): ContentActivity => {
          const minutes = row.minutes.trim();
          return minutes === "" ? { description: row.description.trim() } : { description: row.description.trim(), minutes: Number(minutes) };
        });
      if (rows.length > 0) out[field.key] = rows;
    } else {
      const text = (state.texts[field.key] ?? "").trim();
      if (text) out[field.key] = text;
    }
  }
  return out;
}

export type SectionProblem = "tooLong" | "activityDescription" | "activityMinutes" | "tooManyActivities";

const length = (text: string) => [...text.trim()].length;
const validMinutes = (typed: string) => {
  const minutes = typed.trim();
  if (minutes === "") return true;
  if (!/^\d{1,4}$/.test(minutes)) return false;
  const n = Number(minutes);
  return n >= LIMITS.minutesMin && n <= LIMITS.minutesMax;
};

/** What the API would refuse, by section key. Empty sections are fine: a draft may be partly filled. */
export function contentProblems(fields: readonly TemplateField[], state: ContentState): Record<string, SectionProblem> {
  const out: Record<string, SectionProblem> = {};
  for (const field of fields) {
    if (field.type === "ACTIVITIES") {
      const rows = (state.activities[field.key] ?? []).filter((row) => !emptyRow(row));
      if (rows.length > LIMITS.activities) out[field.key] = "tooManyActivities";
      else if (rows.some((row) => row.description.trim() === "")) out[field.key] = "activityDescription";
      else if (rows.some((row) => length(row.description) > field.maxLength)) out[field.key] = "tooLong";
      else if (rows.some((row) => !validMinutes(row.minutes))) out[field.key] = "activityMinutes";
    } else if (length(state.texts[field.key] ?? "") > field.maxLength) {
      out[field.key] = "tooLong";
    }
  }
  return out;
}

/** The required sections the content leaves empty (what a submission will be refused for). */
export function missingRequired(fields: readonly TemplateField[], content: Content): TemplateField[] {
  return fields.filter((field) => {
    if (!field.required) return false;
    return field.type === "ACTIVITIES" ? activitiesOf(content[field.key]).length === 0 : textOf(content[field.key]).trim() === "";
  });
}

/** The section keys a refusal names (`field` of a content problem, `fields` of a refused submission). */
export function problemSections(error: unknown): string[] {
  if (!(error instanceof ApiRequestError) || !error.problem) return [];
  const { field, fields } = error.problem as unknown as { field?: unknown; fields?: unknown };
  const out: string[] = [];
  if (typeof field === "string") out.push(field);
  if (Array.isArray(fields)) for (const f of fields) if (typeof f === "string") out.push(f);
  return out;
}
