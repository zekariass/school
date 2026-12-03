import { describe, expect, it } from 'vitest';

import {
  FEEDBACK_LIMIT,
  answerFor,
  applyWritten,
  buildEntry,
  draftOf,
  isDirty,
  markKind,
  nextStudentId,
  parseScore,
  rosterRows,
  type MarkDraft,
  type RubricState,
} from './marks';
import type { Assessment, AssessmentResults, GradingResult, ResultsWritten } from './types';

const result = (over: Partial<GradingResult> = {}): GradingResult => ({
  assessmentId: 'a',
  studentId: 's1',
  absent: false,
  excused: false,
  status: 'DRAFT',
  version: 3,
  score: 30,
  rubricScores: [],
  ...over,
});

const NONE: RubricState = { kind: 'none' };
const draft = (over: Partial<MarkDraft> = {}): MarkDraft => ({ kind: 'marked', score: '30', levels: {}, feedback: '', ...over });

describe('the draft', () => {
  it('shows what is stored, and starts at "marked" when there is nothing', () => {
    expect(draftOf(undefined)).toEqual({ kind: 'marked', score: '', levels: {}, feedback: '' });
    expect(draftOf(result({ score: 0 }))).toMatchObject({ kind: 'marked', score: '0' });
    expect(draftOf(result({ score: undefined, absent: true, feedback: 'x' }))).toMatchObject({ kind: 'absent', score: '', feedback: 'x' });
    expect(markKind(result({ score: undefined, excused: true }))).toBe('excused');
    expect(markKind(result({ score: undefined }))).toBe('none');
  });

  it('knows when something changed', () => {
    const opened = draft({ levels: { c: 'l1' } });
    expect(isDirty(opened, { ...opened })).toBe(false);
    expect(isDirty(opened, { ...opened, score: '31' })).toBe(true);
    expect(isDirty(opened, { ...opened, levels: { c: 'l2' } })).toBe(true);
    expect(isDirty(opened, { ...opened, feedback: 'well done' })).toBe(true);
  });
});

describe('a typed score', () => {
  it('takes at most two decimals, a comma or a point, and never a negative number', () => {
    expect(parseScore('34')).toBe(34);
    expect(parseScore(' 7,5 ')).toBe(7.5);
    expect(parseScore('0')).toBe(0);
    for (const bad of ['', '-1', '1.234', 'A', '1e3', '.', '3,,1']) expect(parseScore(bad), bad).toBeNull();
  });
});

describe('the entry that is sent', () => {
  it('carries the version the editor saw, and none when there was no result', () => {
    expect(buildEntry('s1', draft(), draft(), result(), NONE)).toEqual({ ok: true, entry: { studentId: 's1', expectedVersion: 3, score: 30 } });
    expect(buildEntry('s1', draft(), draftOf(undefined), undefined, NONE)).toEqual({ ok: true, entry: { studentId: 's1', score: 30 } });
  });

  it('sends the note only when it was changed (empty clears it)', () => {
    const opened = draft({ feedback: 'old' });
    expect(buildEntry('s1', opened, opened, result(), NONE)).toEqual({ ok: true, entry: { studentId: 's1', expectedVersion: 3, score: 30 } });
    expect(buildEntry('s1', { ...opened, feedback: '' }, opened, result(), NONE)).toMatchObject({ entry: { feedback: '' } });
    expect(buildEntry('s1', draft({ feedback: 'x'.repeat(FEEDBACK_LIMIT + 1) }), draft(), result(), NONE)).toEqual({ ok: false, problem: 'feedbackTooLong' });
  });

  it('says absent, excused or nothing', () => {
    expect(buildEntry('s1', draft({ kind: 'absent' }), draft(), result(), NONE)).toEqual({ ok: true, entry: { studentId: 's1', expectedVersion: 3, absent: true } });
    expect(buildEntry('s1', draft({ kind: 'excused' }), draft(), result(), NONE)).toMatchObject({ entry: { excused: true } });
    expect(buildEntry('s1', draft({ kind: 'none' }), draft(), result(), NONE)).toEqual({ ok: true, entry: { studentId: 's1', expectedVersion: 3 } });
    expect(buildEntry('s1', draft({ kind: 'none' }), draftOf(undefined), undefined, NONE)).toEqual({ ok: false, problem: 'nothingToSave' });
  });

  it('refuses a score that is not a number', () => {
    expect(buildEntry('s1', draft({ score: 'abc' }), draft(), result(), NONE)).toEqual({ ok: false, problem: 'scoreInvalid' });
  });

  it('with a rubric sends the levels and never a score, keeping the notes on the criteria', () => {
    const stored = result({ rubricScores: [{ criterionId: 'c1', levelId: 'l1', points: 1, comment: 'neat' }] });
    const opened = draftOf(stored);
    const rubric: RubricState = { kind: 'criteria', ids: ['c1', 'c2'] };
    expect(buildEntry('s1', opened, opened, stored, rubric)).toEqual({ ok: false, problem: 'rubricIncomplete' });
    const full = { ...opened, levels: { c1: 'l2', c2: 'm1' } };
    expect(buildEntry('s1', full, opened, stored, rubric)).toEqual({
      ok: true,
      entry: { studentId: 's1', expectedVersion: 3, rubricScores: [{ criterionId: 'c1', levelId: 'l2', comment: 'neat' }, { criterionId: 'c2', levelId: 'm1' }] },
    });
  });

  it('with a rubric the caller cannot read, only keeps the stored levels (a note may change)', () => {
    const stored = result({ rubricScores: [{ criterionId: 'c1', levelId: 'l1', points: 1 }] });
    const opened = draftOf(stored);
    const unavailable: RubricState = { kind: 'unavailable' };
    expect(buildEntry('s1', { ...opened, feedback: 'n' }, opened, stored, unavailable)).toMatchObject({ entry: { feedback: 'n', rubricScores: [{ criterionId: 'c1', levelId: 'l1' }] } });
    expect(buildEntry('s1', draftOf(undefined), draftOf(undefined), undefined, unavailable)).toEqual({ ok: false, problem: 'rubricMissing' });
    expect(buildEntry('s1', { ...opened, kind: 'absent' }, opened, stored, unavailable)).toMatchObject({ entry: { absent: true } });
  });

  it('writes "use mine" over the other result with its version, leaving their note when mine did not change', () => {
    const opened = draft({ feedback: 'old' });
    const theirs = result({ version: 9, feedback: 'theirs' });
    expect(buildEntry('s1', { ...opened, score: '12' }, opened, theirs, NONE)).toEqual({ ok: true, entry: { studentId: 's1', expectedVersion: 9, score: 12 } });
  });
});

const assessment = { id: 'a' } as Assessment;
const written = (outcomes: ResultsWritten['outcomes']): ResultsWritten => ({ assessment, outcomes, saved: 0, unchanged: 0, conflicts: 0, rejected: 0 });

describe("the API's answer", () => {
  it('is read per student', () => {
    const theirs = result({ version: 5 });
    expect(answerFor(written([{ studentId: 's1', outcome: 'SAVED' }]), 's1')).toEqual({ kind: 'saved' });
    expect(answerFor(written([{ studentId: 's1', outcome: 'UNCHANGED' }]), 's1')).toEqual({ kind: 'saved' });
    expect(answerFor(written([{ studentId: 's1', outcome: 'CONFLICT', result: theirs }]), 's1')).toEqual({ kind: 'conflict', theirs });
    expect(answerFor(written([{ studentId: 's1', outcome: 'REJECTED', code: 'grading.score_out_of_range' }]), 's1')).toEqual({ kind: 'rejected', code: 'grading.score_out_of_range' });
    expect(answerFor(written([]), 's1')).toEqual({ kind: 'rejected', code: undefined });
  });

  it('replaces exactly the results it sent back', () => {
    const data: AssessmentResults = { assessment, canWrite: true, students: [], results: [result(), result({ studentId: 's2', score: 10 })] };
    const next = applyWritten(data, written([{ studentId: 's2', outcome: 'SAVED', result: result({ studentId: 's2', score: 11 }) }, { studentId: 's3', outcome: 'SAVED', result: result({ studentId: 's3' }) }]));
    expect(next.results.map((entry) => [entry.studentId, entry.score])).toEqual([['s1', 30], ['s2', 11], ['s3', 30]]);
  });
});

describe('the roster', () => {
  const students = [
    { studentId: 's2', displayName: 'B' },
    { studentId: 's1', displayName: 'A' },
  ];
  it("keeps the API's order and shows no result where there is none", () => {
    expect(rosterRows({ students, results: [result()] }).map((row) => [row.student.studentId, row.result?.score])).toEqual([['s2', undefined], ['s1', 30]]);
  });
  it('finds the next student', () => {
    expect(nextStudentId(students, 's2')).toBe('s1');
    expect(nextStudentId(students, 's1')).toBeNull();
    expect(nextStudentId(students, 'x')).toBeNull();
  });
});
