import type { AssessmentResults, GradingResult, GradingStudent, ResultEntry, ResultOutcome, ResultsWritten, RubricScoreEntry } from './types';

/**
 * One student's mark as a teacher types it, and what is sent for it. Nothing here knows the assessment's maximum, works out a
 * score or a grade, or decides who may write: the API answers each entry (a score out of range is a REJECTED code).
 */

/** The API's limit of the note to the student. */
export const FEEDBACK_LIMIT = 1000;

export type MarkKind = 'marked' | 'absent' | 'excused' | 'none';

export const MARK_KINDS: readonly MarkKind[] = ['marked', 'absent', 'excused', 'none'];

export interface MarkDraft {
  kind: MarkKind;
  /** What is typed for the score (comma or point). */
  score: string;
  /** The chosen level of each rubric criterion (criterion id to level id). */
  levels: Record<string, string>;
  feedback: string;
}

export function markKind(result: Pick<GradingResult, 'absent' | 'excused' | 'score'> | undefined): MarkKind {
  if (result?.absent) return 'absent';
  if (result?.excused) return 'excused';
  return result?.score === undefined || result.score === null ? 'none' : 'marked';
}

/** The draft of the sheet when it opens: what is stored, or "marked" ready for typing when there is nothing yet. */
export function draftOf(result: GradingResult | undefined): MarkDraft {
  const kind = markKind(result);
  return {
    kind: result ? kind : 'marked',
    score: kind === 'marked' ? String(result!.score) : '',
    levels: Object.fromEntries((result?.rubricScores ?? []).map((entry) => [entry.criterionId, entry.levelId])),
    feedback: result?.feedback ?? '',
  };
}

export function isDirty(opened: MarkDraft, draft: MarkDraft): boolean {
  return opened.kind !== draft.kind || opened.score.trim() !== draft.score.trim() || opened.feedback !== draft.feedback || !sameLevels(opened.levels, draft.levels);
}

function sameLevels(a: Record<string, string>, b: Record<string, string>): boolean {
  const keys = Object.keys(a);
  return keys.length === Object.keys(b).length && keys.every((key) => a[key] === b[key]);
}

/** A score as typed: digits with at most two decimals, never negative. `null` for anything else. */
export function parseScore(text: string): number | null {
  const raw = text.trim().replace(',', '.');
  if (!/^\d{1,5}(\.\d{0,2})?$/.test(raw)) return null;
  return Number(raw);
}

/** The assessment's rubric as the sheet knows it: none, its criteria ids, or one the caller cannot read. */
export type RubricState = { kind: 'none' } | { kind: 'criteria'; ids: readonly string[] } | { kind: 'unavailable' };

export type EntryProblem = 'nothingToSave' | 'scoreInvalid' | 'rubricIncomplete' | 'rubricMissing' | 'feedbackTooLong';

export type BuiltEntry = { ok: true; entry: ResultEntry } | { ok: false; problem: EntryProblem };

/**
 * The entry that carries a draft: the full state of the result with the version the editor saw (so a result that changed since
 * is a CONFLICT and nothing is overwritten). `opened` is what the sheet showed when it opened (the note is sent only when it was
 * changed); `current` is the stored result the entry is written over. With a rubric no score is ever sent: the API computes it
 * from the levels, and the notes already on the criteria are sent back unchanged.
 */
export function buildEntry(studentId: string, draft: MarkDraft, opened: MarkDraft, current: GradingResult | undefined, rubric: RubricState): BuiltEntry {
  if (draft.feedback.length > FEEDBACK_LIMIT) return { ok: false, problem: 'feedbackTooLong' };
  const noteChanged = draft.feedback !== opened.feedback;
  const common = { studentId, ...(current ? { expectedVersion: current.version } : {}), ...(noteChanged ? { feedback: draft.feedback } : {}) };

  switch (draft.kind) {
    case 'absent':
      return { ok: true, entry: { ...common, absent: true } };
    case 'excused':
      return { ok: true, entry: { ...common, excused: true } };
    case 'none':
      if (!current && !draft.feedback.trim()) return { ok: false, problem: 'nothingToSave' };
      return { ok: true, entry: common };
    case 'marked': {
      if (rubric.kind === 'none') {
        const score = parseScore(draft.score);
        return score === null ? { ok: false, problem: 'scoreInvalid' } : { ok: true, entry: { ...common, score } };
      }
      const comments = new Map((current?.rubricScores ?? []).map((entry) => [entry.criterionId, entry.comment]));
      let ids: readonly string[];
      if (rubric.kind === 'criteria') ids = rubric.ids;
      else if (current && current.rubricScores.length > 0 && sameLevels(opened.levels, draft.levels)) ids = Object.keys(draft.levels);
      else return { ok: false, problem: 'rubricMissing' };
      if (ids.some((id) => !draft.levels[id])) return { ok: false, problem: 'rubricIncomplete' };
      const rubricScores: RubricScoreEntry[] = ids.map((criterionId) => {
        const comment = comments.get(criterionId);
        return { criterionId, levelId: draft.levels[criterionId]!, ...(comment ? { comment } : {}) };
      });
      return { ok: true, entry: { ...common, rubricScores } };
    }
  }
}

export type WriteAnswer =
  | { kind: 'saved' }
  /** Somebody else changed the result: nothing was overwritten, and this is what is stored now. */
  | { kind: 'conflict'; theirs: GradingResult | undefined }
  | { kind: 'rejected'; code: string | undefined };

/** What the API answered for one student. A missing answer counts as not accepted. */
export function answerFor(written: Pick<ResultsWritten, 'outcomes'>, studentId: string): WriteAnswer {
  const outcome: ResultOutcome | undefined = written.outcomes.find((candidate) => candidate.studentId === studentId);
  switch (outcome?.outcome) {
    case 'SAVED':
    case 'UNCHANGED':
      return { kind: 'saved' };
    case 'CONFLICT':
      return { kind: 'conflict', theirs: outcome.result };
    default:
      return { kind: 'rejected', code: outcome?.code };
  }
}

/** The stored results after a write: each result the API sent back replaces the one on screen. Nothing else changes. */
export function applyWritten(data: AssessmentResults, written: ResultsWritten): AssessmentResults {
  const sentBack = new Map(written.outcomes.flatMap((outcome) => (outcome.result ? [[outcome.studentId, outcome.result] as const] : [])));
  const results = data.results.map((result) => sentBack.get(result.studentId) ?? result);
  const known = new Set(data.results.map((result) => result.studentId));
  for (const [studentId, result] of sentBack) if (!known.has(studentId)) results.push(result);
  return { ...data, assessment: written.assessment, results };
}

export interface RosterRow {
  student: GradingStudent;
  result: GradingResult | undefined;
}

/** The class in the API's roster order, each student with their stored result. */
export function rosterRows(data: Pick<AssessmentResults, 'students' | 'results'>): RosterRow[] {
  const byStudent = new Map(data.results.map((result) => [result.studentId, result]));
  return data.students.map((student) => ({ student, result: byStudent.get(student.studentId) }));
}

/** The student after this one in the roster, for "save and next". */
export function nextStudentId(students: readonly GradingStudent[], studentId: string): string | null {
  const index = students.findIndex((student) => student.studentId === studentId);
  return index < 0 ? null : (students[index + 1]?.studentId ?? null);
}
