import { pickText } from "./text";
import type { Adoption, GradeMapping, Level, SchoolVersion, Subject, SubjectMapping } from "./types";

/**
 * A school's own side of the curriculum: which versions it follows, and how its grades and subjects map to them. Only the
 * shaping of what the API sent lives here; the API decides who may adopt or map (`school.curriculum.manage`) and refuses a
 * version the school does not follow today (422 `curriculum.version_not_adopted`).
 */

/** The versions the school follows today (the API marks them `current`). */
export function currentAdoptions(adoptions: readonly Adoption[]): Adoption[] {
  return adoptions.filter((a) => a.current);
}

/** The history: adoptions that ended or have not begun, newest start first. */
export function pastAdoptions(adoptions: readonly Adoption[]): Adoption[] {
  return adoptions.filter((a) => !a.current).sort((a, b) => b.adoptedFrom.localeCompare(a.adoptedFrom));
}

/**
 * The versions a school could adopt: ACTIVE and in force today (as the API lists them), not the ones it follows already. A
 * version that clashes with an earlier adoption is still refused by the API (409 `curriculum.adoption_overlaps`).
 */
export function adoptableVersions(versions: readonly SchoolVersion[], adoptions: readonly Adoption[]): SchoolVersion[] {
  const followed = new Set(currentAdoptions(adoptions).map((a) => a.version.id));
  return versions.filter((v) => v.status === "ACTIVE" && v.effectiveToday && !followed.has(v.id));
}

export interface VersionedOption {
  value: string;
  label: string;
  versionId: string;
}

/** "Version — Level" for the levels of every version the school follows, so one select can serve two versions. */
export function levelOptions(versions: readonly { id: string; versionLabel: string }[], levelsOf: (versionId: string) => readonly Level[] | undefined, locale: string): VersionedOption[] {
  return versions.flatMap((v) =>
    [...(levelsOf(v.id) ?? [])]
      .sort((a, b) => a.sequence - b.sequence)
      .map((level) => ({ value: level.id, versionId: v.id, label: versions.length > 1 ? `${v.versionLabel}: ${pickText(level.name, locale)}` : pickText(level.name, locale) })),
  );
}

export function subjectOptions(versions: readonly { id: string; versionLabel: string }[], subjectsOf: (versionId: string) => readonly Subject[] | undefined, locale: string): VersionedOption[] {
  return versions.flatMap((v) =>
    [...(subjectsOf(v.id) ?? [])].map((subject) => ({ value: subject.id, versionId: v.id, label: versions.length > 1 ? `${v.versionLabel}: ${pickText(subject.name, locale)}` : pickText(subject.name, locale) })),
  );
}

/** Whether a grade is mapped (the mapping is kept after an adoption ends, so a mapped grade may point at an old version). */
export function gradeMapped(grade: GradeMapping): boolean {
  return !!grade.academicLevelId;
}

export function subjectMapped(subject: SubjectMapping): boolean {
  return !!subject.curriculumSubjectId;
}

export interface MappingProgress {
  grades: { mapped: number; total: number };
  subjects: { mapped: number; total: number };
}

/** How much of the school is mapped; without a mapped subject nobody can record mastery for it. */
export function mappingProgress(grades: readonly GradeMapping[], subjects: readonly SubjectMapping[]): MappingProgress {
  return {
    grades: { mapped: grades.filter(gradeMapped).length, total: grades.length },
    subjects: { mapped: subjects.filter(subjectMapped).length, total: subjects.length },
  };
}

/** The versions among `options` that a mapping's own version is not in: a mapping to a version the school no longer follows. */
export function staleMapping(versionId: string | undefined, followed: readonly { id: string }[]): boolean {
  return !!versionId && !followed.some((v) => v.id === versionId);
}
