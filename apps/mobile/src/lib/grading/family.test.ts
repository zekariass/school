import { describe, expect, it } from 'vitest';

import { chooseResultsChild, mergeResults, offersResults, rankLines, resultKind, subjectSections } from './family';
import type { FamilyPeriodGrade, FamilyResult, GradingCapabilities } from './types';

const result = (assessmentId: string, subjectId: string | undefined, subjectName: string | undefined = subjectId): FamilyResult => ({
  assessmentId,
  assessmentType: 'EXAM',
  classId: 'c',
  title: 't',
  absent: false,
  excused: false,
  publishedAt: '2026-01-01T00:00:00Z',
  rubricScores: [],
  ...(subjectId ? { subjectId, subjectName: subjectName! } : {}),
});

const line = (subjectId: string): FamilyPeriodGrade => ({ classId: 'c', subjectId, subjectName: subjectId, academicPeriodId: 'p', publishedAt: '2026-01-01T00:00:00Z' });

describe('subject sections', () => {
  it('keeps the API order, drops nothing and puts a line without results at the end', () => {
    const results = [result('a1', 'math'), result('a2', undefined), result('a3', 'art'), result('a4', 'math')];
    const sections = subjectSections(results, [line('music'), line('math')]);
    expect(sections.map((section) => section.key)).toEqual(['math', '', 'art', 'music']);
    expect(sections[0]!.results.map((entry) => entry.assessmentId)).toEqual(['a1', 'a4']);
    expect(sections[0]!.lines).toHaveLength(1);
    expect(sections.flatMap((section) => section.results)).toHaveLength(results.length);
    expect(sections.flatMap((section) => section.lines)).toHaveLength(2);
  });

  it('shows a result once even when two pages repeat it', () => {
    expect(mergeResults([{ items: [result('a1', 'm'), result('a2', 'm')] }, { items: [result('a2', 'm'), result('a3', 'm')] }]).map((entry) => entry.assessmentId)).toEqual(['a1', 'a2', 'a3']);
  });
});

describe('a result as sent', () => {
  it('knows absent, excused, a score of zero and no mark', () => {
    expect(resultKind({ absent: true, excused: false })).toBe('absent');
    expect(resultKind({ absent: false, excused: true })).toBe('excused');
    expect(resultKind({ absent: false, excused: false, score: 0 })).toBe('score');
    expect(resultKind({ absent: false, excused: false })).toBe('none');
  });
});

describe('ranks', () => {
  it('says nothing about a rank the API did not send', () => {
    expect(rankLines({})).toEqual([]);
    expect(rankLines({ classSize: 30, gradeSize: 90 })).toEqual([]);
  });
  it('shows exactly what was sent', () => {
    expect(rankLines({ classRank: 2 })).toEqual([{ key: 'family.grading.overall.classRank', values: { rank: 2 } }]);
    expect(rankLines({ classRank: 2, classSize: 30, gradeRank: 5, gradeSize: 90 })).toEqual([
      { key: 'family.grading.overall.classRankOf', values: { rank: 2, size: 30 } },
      { key: 'family.grading.overall.gradeRankOf', values: { rank: 5, size: 90 } },
    ]);
  });
});

describe('entry points', () => {
  const caps: GradingCapabilities = { enabled: true, canManage: false, canReadAll: false, teaches: false, student: true, guardian: false };
  it('offers results only on a positive answer for that kind of reader', () => {
    expect(offersResults(undefined, 'student')).toBe(false);
    expect(offersResults(caps, 'student')).toBe(true);
    expect(offersResults(caps, 'guardian')).toBe(false);
    expect(offersResults({ ...caps, enabled: false }, 'student')).toBe(false);
  });
});

describe("a guardian's child", () => {
  const kids = [
    { studentId: 'a', schools: [{ schoolId: 's1' }] },
    { studentId: 'b', schools: [{ schoolId: 's2' }] },
  ];
  it('opens the child asked for, and nobody else when that child is not offered', () => {
    expect(chooseResultsChild(kids, 'b', null)?.studentId).toBe('b');
    expect(chooseResultsChild(kids, 'zzz', 's1')).toBeNull();
  });
  it('else a child of the school a notification names, else the first', () => {
    expect(chooseResultsChild(kids, undefined, 's2')?.studentId).toBe('b');
    expect(chooseResultsChild(kids, undefined, undefined)?.studentId).toBe('a');
    expect(chooseResultsChild([], undefined, undefined)).toBeNull();
  });
});
