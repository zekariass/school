import type { Evidence, EvidenceSource, Mastery, MasteryLevel, Objective, Texts } from './types';

/**
 * Layout helpers for what a student, a guardian or a teacher reads. Mastery is a teacher's decision about a child (never
 * automatic: evidence is not mastery). Nothing here filters or reorders what the API sent, and policy stays with the API.
 */

/** The five levels in order, lowest first. */
export const MASTERY_LEVELS = ['NOT_STARTED', 'EMERGING', 'DEVELOPING', 'PROFICIENT', 'MASTERED'] as const satisfies readonly MasteryLevel[];

/** Catalog keys by enum value, written out so the type checker verifies them and a test checks that each exists in en and am. */
export const LEVEL_LABEL = {
  NOT_STARTED: 'mobile.curriculum.level.NOT_STARTED',
  EMERGING: 'mobile.curriculum.level.EMERGING',
  DEVELOPING: 'mobile.curriculum.level.DEVELOPING',
  PROFICIENT: 'mobile.curriculum.level.PROFICIENT',
  MASTERED: 'mobile.curriculum.level.MASTERED',
} as const satisfies Record<MasteryLevel, string>;

export const EVIDENCE_SOURCE_LABEL = {
  ASSESSMENT_RESULT: 'mobile.curriculum.evidenceSource.ASSESSMENT_RESULT',
  QUIZ_ATTEMPT: 'mobile.curriculum.evidenceSource.QUIZ_ATTEMPT',
  PORTFOLIO_ITEM: 'mobile.curriculum.evidenceSource.PORTFOLIO_ITEM',
} as const satisfies Record<EvidenceSource, string>;

export function isMasteryLevel(value: string): value is MasteryLevel {
  return (MASTERY_LEVELS as readonly string[]).includes(value);
}

export function isEvidenceSource(value: string): value is EvidenceSource {
  return value in EVIDENCE_SOURCE_LABEL;
}

/** How many of the four steps are filled for a level (NOT_STARTED has none). Drawn as steps and always said in words. */
export function filledSteps(level: string): number {
  const index = (MASTERY_LEVELS as readonly string[]).indexOf(level);
  return index < 0 ? 0 : index;
}

/** The number of steps drawn (every level but the first). */
export const STEP_COUNT = MASTERY_LEVELS.length - 1;

/** An evidence score is 0 to 1 (absent for a portfolio item); shown as a whole percentage. */
export function scorePercent(score: number | null | undefined): number | null {
  if (score === null || score === undefined || !Number.isFinite(score)) return null;
  return Math.round(Math.min(1, Math.max(0, score)) * 100);
}

/** How many of the listed decisions are at each level (a count of what is on screen, not of the whole record). */
export function levelCounts(items: readonly Pick<Mastery, 'level'>[]): Record<MasteryLevel, number> {
  const out = Object.fromEntries(MASTERY_LEVELS.map((level) => [level, 0])) as Record<MasteryLevel, number>;
  for (const item of items) if (isMasteryLevel(item.level)) out[item.level] += 1;
  return out;
}

/** Pages are merged in the order the API sent them; this only guards against a repeated row after paging. */
export function mergePages<T extends { id: string }>(pages: readonly { items: readonly T[] }[] | undefined): T[] {
  const seen = new Set<string>();
  const out: T[] = [];
  for (const page of pages ?? []) {
    for (const item of page.items) {
      if (seen.has(item.id)) continue;
      seen.add(item.id);
      out.push(item);
    }
  }
  return out;
}

/** A text kept per language: the viewer's language, else English, else the first the API sent. Never a list of languages in code. */
export function pickText(map: Texts | undefined, locale: string): string {
  if (!map) return '';
  const base = locale.split('-')[0] ?? locale;
  return map[locale] ?? map[base] ?? map['en'] ?? Object.values(map)[0] ?? '';
}

/** The code (when there is one) and the description of an objective in the viewer's language. */
export function objectiveLine(objective: Pick<Objective, 'code' | 'description'>, locale: string): { code: string; text: string } {
  return { code: objective.code ?? '', text: pickText(objective.description, locale) };
}

/** The basis note is only ever shown when the API sent it (staff); it is never filled in or guessed. */
export function hasBasisNote(item: Pick<Mastery, 'basisNote'>): boolean {
  return typeof item.basisNote === 'string' && item.basisNote.trim() !== '';
}

export type { Evidence };

// --- who is offered what (convenience only: the API decides again) ---------------------------------------------------------------

/**
 * Whether the class page offers the progress tile: the person teaches an active class and the school's capabilities say that the
 * curriculum is on and that this person may use it. Nothing is offered until the API answered.
 */
export function classOffersProgress(
  cls: { role: string; status: string } | undefined,
  capabilities: { enabled: boolean; canBrowse: boolean } | undefined,
): boolean {
  return cls?.role === 'TEACHER' && cls.status === 'ACTIVE' && capabilities?.enabled === true && capabilities.canBrowse;
}

/** A class the API says the person may record mastery in (`masteryScopes` of the school's curriculum capabilities). */
export interface MasteryScope {
  classId: string;
  subjectIds: readonly string[];
}

/**
 * Whether to offer "record a level" for a class: only when the API's capabilities (`canRecordMastery`, `masteryScopes`: the rule
 * the write endpoint enforces, computed by the same code) list the class with at least one subject the person may decide for.
 * Nothing is offered until the API answered; the API still decides each record (the student, the objective's subject).
 */
export function canOfferMastery(
  capabilities: { canRecordMastery: boolean; masteryScopes: readonly MasteryScope[] } | undefined,
  classId: string | undefined,
): boolean {
  if (!capabilities?.canRecordMastery || classId === undefined) return false;
  return capabilities.masteryScopes.some((scope) => scope.classId === classId && scope.subjectIds.length > 0);
}

/** The student's own (school, student) pairs offered to a student: the schools whose capabilities say the curriculum is on. */
export function offersStudent(capabilities: { enabled: boolean } | undefined): boolean {
  return capabilities?.enabled === true;
}

export interface ProgressChild {
  studentId: string;
  schools: readonly { schoolId: string }[];
}

/** The child a guardian's page opens on: the one asked for, else the first. The caller passes only children whose link allows academics. */
export function chooseChild<T extends ProgressChild>(children: readonly T[], studentId: string | null | undefined): T | null {
  if (studentId) return children.find((child) => child.studentId === studentId) ?? null;
  return children[0] ?? null;
}

// --- recording a level --------------------------------------------------------------------------------------------------------

/** The API's limit on the teacher's reason. */
export const BASIS_NOTE_MAX = 500;
/** The API refuses a search shorter than this (422 `curriculum.search_invalid`). */
export const SEARCH_MIN = 2;
export const SEARCH_MAX = 100;

/** The text to search for, trimmed, or null while it is too short or too long for the API. */
export function searchTerm(typed: string): string | null {
  const term = typed.trim();
  const length = [...term].length;
  return length >= SEARCH_MIN && length <= SEARCH_MAX ? term : null;
}

/** The trimmed note for a request: empty becomes absent. */
export function cleanNote(note: string): string | undefined {
  const trimmed = note.trim();
  return trimmed === '' ? undefined : trimmed;
}

export type RecordProblem = 'objective' | 'level' | 'note';

/** What is missing or wrong before the decision may be sent (the first problem only: the sheet shows one at a time). */
export function recordProblem(form: { objectiveId: string | null; level: string | null; note: string }): RecordProblem | null {
  if (!form.objectiveId) return 'objective';
  if (!form.level || !isMasteryLevel(form.level)) return 'level';
  if ([...form.note.trim()].length > BASIS_NOTE_MAX) return 'note';
  return null;
}
