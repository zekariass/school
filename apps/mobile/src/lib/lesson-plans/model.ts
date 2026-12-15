import { ApiRequestError, isTransportFailure } from '@/lib/api-error';

import type { LessonPlanCapabilities, LessonPlanDecision, LessonPlanStatus, LessonPlanTemplateField, LessonPlanUpdateRequest, PlansScope } from './types';

/**
 * What the lesson-plan screens show and send. A format is data: the plan's `template.fields` are walked in the order the API
 * gave and nothing here knows a section by name. Pure; the API decides again on every call and its sentences are shown as they
 * are. Plan text is plain text: no links, no markup.
 */

export const LIMITS = { title: 200, comment: 2000, activities: 30, minutesMin: 1, minutesMax: 600 } as const;

// --- what is offered ---------------------------------------------------------------------------------------------

/**
 * Whether the phone offers lesson plans: the school has them on and the caller writes plans or may decide them. The phone has no
 * "new plan" and no "plan this week" (the web editor makes plans); a person who can only read every plan or manage formats uses
 * the web.
 */
export function offersLessonPlans(caps: LessonPlanCapabilities | undefined): boolean {
  return !!caps?.enabled && (caps.canCreate || caps.canReview);
}

/** The lists of the phone, in order: own plans, the queue to decide. (`ALL` is a web list.) */
export function plansScopes(caps: LessonPlanCapabilities | undefined): PlansScope[] {
  if (!offersLessonPlans(caps)) return [];
  const scopes: PlansScope[] = [];
  if (caps!.canCreate) scopes.push('MINE');
  if (caps!.canReview) scopes.push('TO_REVIEW');
  return scopes;
}

/** A change after a submission starts the next draft revision (the API's rule), so the person is told first. */
export function startsNewRevision(status: LessonPlanStatus): boolean {
  return status === 'SUBMITTED' || status === 'APPROVED' || status === 'CHANGES_REQUESTED';
}

/** The plan's date for a row or a header: a day, the Monday of its week, or nothing for term and annual plans. */
export function planWhen(plan: { planDate?: string | undefined; weekStart?: string | undefined }): { kind: 'day' | 'week'; date: string } | null {
  if (plan.planDate) return { kind: 'day', date: plan.planDate };
  if (plan.weekStart) return { kind: 'week', date: plan.weekStart };
  return null;
}

/** The heading a section has in the person's language: theirs, else English, else the first the API sent. */
export function pickLabel(map: Readonly<Record<string, string>> | undefined, locale: string): string {
  if (!map) return '';
  const base = locale.split('-')[0] ?? locale;
  return map[locale] ?? map[base] ?? map.en ?? Object.values(map)[0] ?? '';
}

// --- content ------------------------------------------------------------------------------------------------------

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
export const newRow = (description = '', minutes = ''): ActivityRow => ({ key: ++rowKey, description, minutes });

/** The activities a stored value holds (a value of another shape holds none). */
export function activitiesOf(value: unknown): ContentActivity[] {
  if (!Array.isArray(value)) return [];
  const out: ContentActivity[] = [];
  for (const row of value) {
    if (typeof row !== 'object' || row === null) continue;
    const { description, minutes } = row as { description?: unknown; minutes?: unknown };
    if (typeof description !== 'string') continue;
    out.push(typeof minutes === 'number' ? { description, minutes } : { description });
  }
  return out;
}

export const textOf = (value: unknown): string => (typeof value === 'string' ? value : '');

/** The total of the minutes given (rows without a time count nothing). */
export const totalMinutes = (rows: readonly { minutes?: number }[]): number => rows.reduce((sum, row) => sum + (row.minutes ?? 0), 0);

export function formFromContent(fields: readonly LessonPlanTemplateField[], content: Content): ContentState {
  const state: ContentState = { texts: {}, activities: {} };
  for (const field of fields) {
    if (field.type === 'ACTIVITIES') {
      state.activities[field.key] = activitiesOf(content[field.key]).map((a) => newRow(a.description, a.minutes === undefined ? '' : String(a.minutes)));
    } else {
      state.texts[field.key] = textOf(content[field.key]);
    }
  }
  return state;
}

const emptyRow = (row: ActivityRow) => row.description.trim() === '' && row.minutes.trim() === '';

/** What the API takes: the template's sections in its order, empty ones left out, rows with nothing in them dropped. */
export function toContent(fields: readonly LessonPlanTemplateField[], state: ContentState): Content {
  const out: Content = {};
  for (const field of fields) {
    if (field.type === 'ACTIVITIES') {
      const rows = (state.activities[field.key] ?? [])
        .filter((row) => !emptyRow(row))
        .map((row): ContentActivity => {
          const minutes = row.minutes.trim();
          return minutes === '' ? { description: row.description.trim() } : { description: row.description.trim(), minutes: Number(minutes) };
        });
      if (rows.length > 0) out[field.key] = rows;
    } else {
      const text = (state.texts[field.key] ?? '').trim();
      if (text) out[field.key] = text;
    }
  }
  return out;
}

export type SectionProblem = 'tooLong' | 'activityDescription' | 'activityMinutes' | 'tooManyActivities';

const length = (text: string) => [...text.trim()].length;
const validMinutes = (typed: string) => {
  const minutes = typed.trim();
  if (minutes === '') return true;
  if (!/^\d{1,4}$/.test(minutes)) return false;
  const n = Number(minutes);
  return n >= LIMITS.minutesMin && n <= LIMITS.minutesMax;
};

/** What the API would refuse, by section key. Empty sections are fine: a draft may be partly filled. */
export function contentProblems(fields: readonly LessonPlanTemplateField[], state: ContentState): Record<string, SectionProblem> {
  const out: Record<string, SectionProblem> = {};
  for (const field of fields) {
    if (field.type === 'ACTIVITIES') {
      const rows = (state.activities[field.key] ?? []).filter((row) => !emptyRow(row));
      if (rows.length > LIMITS.activities) out[field.key] = 'tooManyActivities';
      else if (rows.some((row) => row.description.trim() === '')) out[field.key] = 'activityDescription';
      else if (rows.some((row) => length(row.description) > field.maxLength)) out[field.key] = 'tooLong';
      else if (rows.some((row) => !validMinutes(row.minutes))) out[field.key] = 'activityMinutes';
    } else if (length(state.texts[field.key] ?? '') > field.maxLength) {
      out[field.key] = 'tooLong';
    }
  }
  return out;
}

/** The required sections the content leaves empty (what a submission will be refused for). */
export function missingRequired(fields: readonly LessonPlanTemplateField[], content: Content): LessonPlanTemplateField[] {
  return fields.filter((field) => {
    if (!field.required) return false;
    return field.type === 'ACTIVITIES' ? activitiesOf(content[field.key]).length === 0 : textOf(content[field.key]).trim() === '';
  });
}

/** A value written with its object keys in one order, so two contents compare by what they hold. */
const stable = (value: unknown): string =>
  JSON.stringify(value, (_key, v: unknown) =>
    v && typeof v === 'object' && !Array.isArray(v) ? Object.fromEntries(Object.entries(v as Record<string, unknown>).sort(([a], [b]) => a.localeCompare(b))) : v,
  );

export interface StoredPlan {
  content: Content;
  version: number;
}

/**
 * The update body of a quick edit: only the sections of the format, and only when something differs from what the form was
 * opened on; `null` when nothing changed. Content replaces the whole content (the API's rule), so it is sent complete. The title
 * and the parent plan are not edited on the phone.
 */
export function buildUpdateBody(fields: readonly LessonPlanTemplateField[], state: ContentState, stored: StoredPlan): LessonPlanUpdateRequest | null {
  const content = toContent(fields, state);
  const before: Content = {};
  for (const field of fields) if (stored.content[field.key] !== undefined) before[field.key] = stored.content[field.key];
  return stable(content) === stable(before) ? null : { version: stored.version, content };
}

/** Writes everything typed over the version the server has now (the person's choice after a version conflict). */
export const buildOverwriteBody = (fields: readonly LessonPlanTemplateField[], state: ContentState, version: number): LessonPlanUpdateRequest => ({
  version,
  content: toContent(fields, state),
});

// --- review -------------------------------------------------------------------------------------------------------

export type ReviewProblem = 'commentRequired' | 'commentTooLong';

export function reviewProblem(decision: LessonPlanDecision, comment: string): ReviewProblem | null {
  const text = comment.trim();
  if ([...text].length > LIMITS.comment) return 'commentTooLong';
  if (decision === 'CHANGES_REQUESTED' && !text) return 'commentRequired';
  return null;
}

// --- failures -----------------------------------------------------------------------------------------------------

export type PlanFailure = 'offline' | 'versionConflict' | 'revisionChanged' | 'other';

/** What kind of refusal an API error is, from its stable code (the screens show the API's own sentence for 'other'). */
export function classifyFailure(error: unknown): PlanFailure {
  if (isTransportFailure(error)) return 'offline';
  if (error instanceof ApiRequestError && error.status === 409) {
    const code = error.problem?.code;
    if (code === 'lesson_plan.version_conflict') return 'versionConflict';
    if (code === 'lesson_plan.revision_changed') return 'revisionChanged';
  }
  return 'other';
}

/** The sections a refusal names (`fields` or `field` of the problem), so they can be marked. */
export function problemSections(error: unknown): string[] {
  if (!(error instanceof ApiRequestError)) return [];
  // `field` and `fields` are members the API adds to a content problem; the generated type does not list them.
  const problem = error.problem as unknown as { field?: unknown; fields?: unknown } | undefined;
  if (Array.isArray(problem?.fields)) return problem.fields.filter((f): f is string => typeof f === 'string');
  return typeof problem?.field === 'string' ? [problem.field] : [];
}
