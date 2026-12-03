import type { FamilyPeriodGrade, FamilyPeriodResult, FamilyResult, GradingCapabilities } from './types';

/**
 * What a student or a guardian reads, laid out exactly as the API sent it. Grouping by subject is layout only: nothing is
 * filtered, summed, averaged, sorted or ranked on the phone, and a rank or an average appears only when the API sent one.
 */

export interface SubjectSection {
  /** The subject's id, or "" for a result of no subject. */
  key: string;
  name: string | undefined;
  /** The published period lines of the subject, in the API's order. */
  lines: FamilyPeriodGrade[];
  /** The published results of the subject, in the API's order. */
  results: FamilyResult[];
}

/**
 * One section per subject: first the subjects of the results in the order they first appear (newest publication first), then the
 * subjects that only have a period line. Every result and every line is in exactly one section.
 */
export function subjectSections(results: readonly FamilyResult[], lines: readonly FamilyPeriodGrade[]): SubjectSection[] {
  const sections = new Map<string, SubjectSection>();
  const section = (key: string, name: string | undefined): SubjectSection => {
    let found = sections.get(key);
    if (!found) {
      found = { key, name, lines: [], results: [] };
      sections.set(key, found);
    }
    found.name ??= name;
    return found;
  };
  for (const result of results) section(result.subjectId ?? '', result.subjectName).results.push(result);
  for (const line of lines) section(line.subjectId, line.subjectName).lines.push(line);
  return [...sections.values()];
}

/** The results of the loaded pages, each once (a page boundary can repeat one). */
export function mergeResults(pages: readonly { items: FamilyResult[] }[] | undefined): FamilyResult[] {
  const seen = new Set<string>();
  const out: FamilyResult[] = [];
  for (const page of pages ?? []) {
    for (const item of page.items) {
      if (seen.has(item.assessmentId)) continue;
      seen.add(item.assessmentId);
      out.push(item);
    }
  }
  return out;
}

export type ResultKind = 'absent' | 'excused' | 'score' | 'none';

export function resultKind(result: Pick<FamilyResult, 'absent' | 'excused' | 'score'>): ResultKind {
  if (result.absent) return 'absent';
  if (result.excused) return 'excused';
  return sent(result.score) ? 'score' : 'none';
}

/** True when the API sent the value (a missing rank, average or score is never filled in). */
export function sent<T>(value: T | null | undefined): value is T {
  return value !== undefined && value !== null;
}

export type RankLine =
  | { key: 'family.grading.overall.classRank' | 'family.grading.overall.gradeRank'; values: { rank: number } }
  | { key: 'family.grading.overall.classRankOf' | 'family.grading.overall.gradeRankOf'; values: { rank: number; size: number } };

/** The rank lines of a period result: only the ranks (and group sizes) the API sent. */
export function rankLines(result: Pick<FamilyPeriodResult, 'classRank' | 'classSize' | 'gradeRank' | 'gradeSize'>): RankLine[] {
  const out: RankLine[] = [];
  if (sent(result.classRank)) {
    out.push(
      sent(result.classSize)
        ? { key: 'family.grading.overall.classRankOf', values: { rank: result.classRank, size: result.classSize } }
        : { key: 'family.grading.overall.classRank', values: { rank: result.classRank } },
    );
  }
  if (sent(result.gradeRank)) {
    out.push(
      sent(result.gradeSize)
        ? { key: 'family.grading.overall.gradeRankOf', values: { rank: result.gradeRank, size: result.gradeSize } }
        : { key: 'family.grading.overall.gradeRank', values: { rank: result.gradeRank } },
    );
  }
  return out;
}

/** Whether a school's capabilities answer offers results to this kind of reader (no answer: not offered). */
export function offersResults(capabilities: GradingCapabilities | undefined, reader: 'student' | 'guardian'): boolean {
  return capabilities?.enabled === true && capabilities[reader] === true;
}

export interface ResultsChild {
  studentId: string;
  schools: readonly { schoolId: string }[];
}

/**
 * The child a guardian's page opens on: the one asked for, else (a notification names only the school) the first child of that
 * school, else the first. The caller passes only children whose link allows academics; the API decides again.
 */
export function chooseResultsChild<T extends ResultsChild>(children: readonly T[], studentId: string | null | undefined, schoolId: string | null | undefined): T | null {
  if (studentId) return children.find((child) => child.studentId === studentId) ?? null;
  return children.find((child) => child.schools.some((school) => school.schoolId === schoolId)) ?? children[0] ?? null;
}
