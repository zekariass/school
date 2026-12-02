/** The version list: grouped by academic year, newest year and newest version first. Pure arrangement of what the API sent. */
import type { Version } from "./queries";

interface YearLike {
  id: string;
  name: string;
  startsOn: string;
  current?: boolean;
}

export interface VersionGroup {
  yearId: string;
  /** Absent when the year is not in the list (the group is still shown). */
  yearName?: string;
  versions: Version[];
}

export function groupVersions(versions: readonly Version[], years: readonly YearLike[]): VersionGroup[] {
  const byYear = new Map<string, Version[]>();
  for (const version of versions) {
    const list = byYear.get(version.academicYearId) ?? [];
    list.push(version);
    byYear.set(version.academicYearId, list);
  }
  const yearOf = new Map(years.map((y) => [y.id, y]));
  const groups: VersionGroup[] = [...byYear.entries()].map(([yearId, list]) => ({
    yearId,
    yearName: yearOf.get(yearId)?.name,
    versions: [...list].sort((a, b) => b.versionNo - a.versionNo || a.id.localeCompare(b.id)),
  }));
  return groups.sort((a, b) => {
    const ya = yearOf.get(a.yearId);
    const yb = yearOf.get(b.yearId);
    if (!!ya?.current !== !!yb?.current) return ya?.current ? -1 : 1;
    return (yb?.startsOn ?? "").localeCompare(ya?.startsOn ?? "") || a.yearId.localeCompare(b.yearId);
  });
}

/** True when a version can still be changed: only a DRAFT (the API refuses everything else with 409 `timetable.version_not_draft`). */
export const isDraft = (version: Pick<Version, "status">): boolean => version.status === "DRAFT";
