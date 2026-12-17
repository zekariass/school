/**
 * The rules of the plan forms (create, edit, review), mirroring the API's so a form can say what is wrong beside the field.
 * Pure; the API decides again on every call.
 */
import { addDays, isIsoDate, mondayOf } from "@/lib/timetable/week";
import { toContent, type Content, type ContentState } from "./content";
import { LIMITS, type CreateRequest, type Decision, type Level, type PlanSummary, type Template, type TemplateField, type UpdateRequest } from "./types";

/** The level one up, or null for an annual plan. */
export function parentLevel(level: Level): Level | null {
  return level === "TERM" ? "ANNUAL" : level === "WEEKLY" ? "TERM" : level === "DAILY" ? "WEEKLY" : null;
}

export interface NewPlanState {
  planLevel: Level;
  classId: string;
  subjectId: string;
  title: string;
  templateId: string;
  academicPeriodId: string;
  /** Any day of the week: its Monday is sent. */
  weekDate: string;
  planDate: string;
  parentPlanId: string;
}

export const initialNewPlan = (today: string): NewPlanState => ({
  planLevel: "DAILY",
  classId: "",
  subjectId: "",
  title: "",
  templateId: "",
  academicPeriodId: "",
  weekDate: today,
  planDate: today,
  parentPlanId: "",
});

export type NewPlanProblem = "classRequired" | "subjectRequired" | "titleRequired" | "titleTooLong" | "periodRequired" | "weekRequired" | "dateRequired";

export function newPlanProblems(state: NewPlanState): NewPlanProblem[] {
  const out: NewPlanProblem[] = [];
  if (!state.classId) out.push("classRequired");
  if (!state.subjectId) out.push("subjectRequired");
  const title = titleProblem(state.title);
  if (title) out.push(title);
  if (state.planLevel === "TERM" && !state.academicPeriodId) out.push("periodRequired");
  if (state.planLevel === "WEEKLY" && !isIsoDate(state.weekDate)) out.push("weekRequired");
  if (state.planLevel === "DAILY" && !isIsoDate(state.planDate)) out.push("dateRequired");
  return out;
}

/** Only the fields of the chosen level go to the API (it refuses a date on a level that takes none). */
export function buildCreateBody(state: NewPlanState): CreateRequest {
  const level = state.planLevel;
  return {
    planLevel: level,
    classId: state.classId,
    subjectId: state.subjectId,
    title: state.title.trim(),
    ...(state.templateId ? { templateId: state.templateId } : {}),
    ...(level === "TERM" ? { academicPeriodId: state.academicPeriodId } : {}),
    ...(level === "WEEKLY" ? { weekStart: mondayOf(state.weekDate) } : {}),
    ...(level === "DAILY" ? { planDate: state.planDate } : {}),
    ...(state.parentPlanId && parentLevel(level) ? { parentPlanId: state.parentPlanId } : {}),
  };
}

/** The Monday and Sunday of the week that holds a day, or null while the day is not a date. */
export function weekOf(date: string): { from: string; to: string } | null {
  if (!isIsoDate(date)) return null;
  const from = mondayOf(date);
  return { from, to: addDays(from, 6) };
}

export interface EditState {
  title: string;
  parentPlanId: string;
  content: ContentState;
}

export type TitleProblem = "titleRequired" | "titleTooLong";

export function titleProblem(title: string): TitleProblem | null {
  const t = title.trim();
  if (!t) return "titleRequired";
  return [...t].length > LIMITS.title ? "titleTooLong" : null;
}

/** A value written with its object keys in one order, so two contents compare by what they hold. */
const stable = (value: unknown): string =>
  JSON.stringify(value, (_key, v: unknown) =>
    v && typeof v === "object" && !Array.isArray(v) ? Object.fromEntries(Object.entries(v as Record<string, unknown>).sort(([a], [b]) => a.localeCompare(b))) : v,
  );

export interface Stored {
  title: string;
  parentPlanId?: string;
  content: Content;
  version: number;
}

/** What changed against what the form was opened on: the update body, or null when nothing did. Content replaces the whole content. */
export function buildUpdateBody(fields: readonly TemplateField[], state: EditState, stored: Stored): UpdateRequest | null {
  const title = state.title.trim();
  const content = toContent(fields, state.content);
  const before: Content = {};
  for (const field of fields) if (stored.content[field.key] !== undefined) before[field.key] = stored.content[field.key];
  const body: UpdateRequest = { version: stored.version };
  let changed = false;
  if (title !== stored.title) {
    body.title = title;
    changed = true;
  }
  if (stable(content) !== stable(before)) {
    body.content = content;
    changed = true;
  }
  if (state.parentPlanId !== (stored.parentPlanId ?? "")) {
    if (state.parentPlanId) body.parentPlanId = state.parentPlanId;
    else body.clearParent = true;
    changed = true;
  }
  return changed ? body : null;
}

/** Writes everything typed over the version the server has now (the person's choice after a version conflict). */
export function buildOverwriteBody(fields: readonly TemplateField[], state: EditState, version: number): UpdateRequest {
  return {
    version,
    title: state.title.trim(),
    content: toContent(fields, state.content),
    ...(state.parentPlanId ? { parentPlanId: state.parentPlanId } : { clearParent: true }),
  };
}

export type ReviewProblem = "commentRequired" | "commentTooLong";

export function reviewProblem(decision: Decision, comment: string): ReviewProblem | null {
  const text = comment.trim();
  if ([...text].length > LIMITS.comment) return "commentTooLong";
  if (decision === "CHANGES_REQUESTED" && !text) return "commentRequired";
  return null;
}

/** The plan's date for a list row or header: a day, the Monday of its week, or nothing for term and annual plans. */
export function planWhen(plan: Pick<PlanSummary, "planDate" | "weekStart">): { kind: "day" | "week"; date: string } | null {
  if (plan.planDate) return { kind: "day", date: plan.planDate };
  if (plan.weekStart) return { kind: "week", date: plan.weekStart };
  return null;
}

/**
 * The classes the list's class filter offers: the classes the school's class list gave (the person's own, or every one they may
 * see) and, for a reviewer who is not `canReadAll`, the classes of the plans the API has listed to them (an appointed head of
 * department reviews classes they do not teach). Nothing is decided here: only classes the API itself named are offered.
 */
export function classFilterOptions(
  known: readonly { id: string; name: string }[],
  listed: ReadonlyMap<string, string>,
): { value: string; label: string }[] {
  const out = new Map<string, string>();
  for (const c of known) out.set(c.id, c.name);
  for (const [id, name] of listed) if (!out.has(id)) out.set(id, name);
  return [...out].map(([value, label]) => ({ value, label })).sort((a, b) => a.label.localeCompare(b.label));
}

/** The classes (id and name) that a list of plans names, added to those already seen. */
export function seenClasses(previous: ReadonlyMap<string, string>, plans: readonly Pick<PlanSummary, "classId" | "className">[]): ReadonlyMap<string, string> {
  let next: Map<string, string> | null = null;
  for (const plan of plans) {
    if (!plan.className || previous.has(plan.classId)) continue;
    next ??= new Map(previous);
    next.set(plan.classId, plan.className);
  }
  return next ?? previous;
}

/** The template a new plan of the level takes when none is named. */
export function defaultTemplate(templates: readonly Template[] | undefined): Template | undefined {
  return templates?.find((t) => t.isDefault) ?? templates?.[0];
}
