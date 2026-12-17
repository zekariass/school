import { addDays, isCivilDate, weekdayOf } from '@/lib/calendar/civil';

import { LIMITS } from './model';
import type { ClassChoice, LessonPlanCreateRequest, LessonPlanLevel, LessonPlanSummary, LessonPlanTemplate, SubjectChoice } from './types';

/**
 * What a new plan needs (the phone mirrors the web's "New plan" form): its level, class, subject, title, the dates its level
 * takes, an optional plan one level up and a format. Pure; the API decides again on every call and its sentences are shown as
 * they are. Nothing here knows a section by name: what is written in the sections comes next, on the plan's own screen.
 */

/** The level one up, or null for an annual plan. */
export function parentLevel(level: LessonPlanLevel): LessonPlanLevel | null {
  return level === 'TERM' ? 'ANNUAL' : level === 'WEEKLY' ? 'TERM' : level === 'DAILY' ? 'WEEKLY' : null;
}

export interface NewPlanState {
  planLevel: LessonPlanLevel;
  classId: string;
  subjectId: string;
  title: string;
  /** Empty: the school's default format of the level. */
  templateId: string;
  academicPeriodId: string;
  /** Any day of the week: its Monday is sent. */
  weekDate: string;
  planDate: string;
  /** Empty: no plan one level up. */
  parentPlanId: string;
}

export const initialNewPlan = (today: string): NewPlanState => ({
  planLevel: 'DAILY',
  classId: '',
  subjectId: '',
  title: '',
  templateId: '',
  academicPeriodId: '',
  weekDate: today,
  planDate: today,
  parentPlanId: '',
});

/** The Monday of the week that holds a day (Gregorian date keys, no time zone). */
export function mondayOf(date: string): string {
  if (!isCivilDate(date)) return date;
  return addDays(date, -((weekdayOf(date) + 6) % 7));
}

/** The Monday and Sunday of the week that holds a day, or null while the day is not a date. */
export function weekOf(date: string): { from: string; to: string } | null {
  if (!isCivilDate(date)) return null;
  const from = mondayOf(date);
  return { from, to: addDays(from, 6) };
}

export type NewPlanProblem = 'classRequired' | 'subjectRequired' | 'titleRequired' | 'titleTooLong' | 'periodRequired' | 'weekRequired' | 'dateRequired';

export function titleProblem(title: string): 'titleRequired' | 'titleTooLong' | null {
  const text = title.trim();
  if (!text) return 'titleRequired';
  return [...text].length > LIMITS.title ? 'titleTooLong' : null;
}

export function newPlanProblems(state: NewPlanState): NewPlanProblem[] {
  const out: NewPlanProblem[] = [];
  if (!state.classId) out.push('classRequired');
  if (!state.subjectId) out.push('subjectRequired');
  const title = titleProblem(state.title);
  if (title) out.push(title);
  if (state.planLevel === 'TERM' && !state.academicPeriodId) out.push('periodRequired');
  if (state.planLevel === 'WEEKLY' && !isCivilDate(state.weekDate)) out.push('weekRequired');
  if (state.planLevel === 'DAILY' && !isCivilDate(state.planDate)) out.push('dateRequired');
  return out;
}

/** Only the fields of the chosen level go to the API (it refuses a date on a level that takes none). */
export function buildCreateBody(state: NewPlanState): LessonPlanCreateRequest {
  const level = state.planLevel;
  return {
    planLevel: level,
    classId: state.classId,
    subjectId: state.subjectId,
    title: state.title.trim(),
    ...(state.templateId ? { templateId: state.templateId } : {}),
    ...(level === 'TERM' ? { academicPeriodId: state.academicPeriodId } : {}),
    ...(level === 'WEEKLY' ? { weekStart: mondayOf(state.weekDate) } : {}),
    ...(level === 'DAILY' ? { planDate: state.planDate } : {}),
    ...(state.parentPlanId && parentLevel(level) ? { parentPlanId: state.parentPlanId } : {}),
  };
}

/**
 * The classes a new plan may be written for: the active classes the person teaches, never as an assistant (the API refuses them
 * anyway). Exactly what the school's class list answered for `mine`; nothing is guessed.
 */
export function classChoices(classes: readonly ClassChoice[] | undefined): ClassChoice[] {
  return (classes ?? []).filter((c) => c.status === 'ACTIVE' && c.myTeacherRole !== 'ASSISTANT').sort((a, b) => a.name.localeCompare(b.name));
}

/** The active subjects the chosen class has (the API decides who may write for which). */
export function subjectChoices(chosen: Pick<ClassChoice, 'subjectIds'> | undefined, subjects: readonly SubjectChoice[] | undefined): SubjectChoice[] {
  if (!chosen) return [];
  return (subjects ?? []).filter((s) => s.active && chosen.subjectIds.includes(s.id)).sort((a, b) => a.name.localeCompare(b.name));
}

/** The plans a new plan may hang under: the person's own of the level above, not archived. */
export function parentChoices(plans: readonly Pick<LessonPlanSummary, 'id' | 'title' | 'status'>[] | undefined): { id: string; title: string }[] {
  return (plans ?? []).filter((p) => p.status !== 'ARCHIVED').map((p) => ({ id: p.id, title: p.title }));
}

/** The format a new plan of the level takes when none is named: the API's default one, else the first it listed. */
export function defaultTemplate(templates: readonly LessonPlanTemplate[] | undefined): LessonPlanTemplate | undefined {
  return templates?.find((t) => t.isDefault) ?? templates?.[0];
}

/** The format on screen: the chosen one, else the default. */
export function chosenTemplate(templates: readonly LessonPlanTemplate[] | undefined, templateId: string): LessonPlanTemplate | undefined {
  return templates?.find((t) => t.id === templateId) ?? defaultTemplate(templates);
}

/** What stays valid when a field changes: the choices below it are reset, as the web form does. */
export function afterLevelChange(state: NewPlanState, planLevel: LessonPlanLevel): NewPlanState {
  return { ...state, planLevel, templateId: '', parentPlanId: '', academicPeriodId: '' };
}

export function afterClassChange(state: NewPlanState, classId: string): NewPlanState {
  return { ...state, classId, subjectId: '', parentPlanId: '', academicPeriodId: '' };
}

export function afterSubjectChange(state: NewPlanState, subjectId: string): NewPlanState {
  return { ...state, subjectId, parentPlanId: '' };
}
