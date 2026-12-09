/**
 * The library as a student or a guardian reads it: only the pure parts (the routes, the schools a person may ask about). What
 * the library holds, and whether a school has it on, is the API's answer; nothing here decides who may read what.
 */
import { activeSchools } from "@/lib/family/schools";

export type LibraryAudience = "student" | "guardian";

/** The address of the library for each audience: a student's own page, or the guardian's under the family pages. */
export const familyLibraryBase = (audience: LibraryAudience): string => (audience === "student" ? "/library" : "/family/library");

/** One resource. Only the two ids go into the path (never a title, a link or a search text). */
export const familyResourcePath = (audience: LibraryAudience, schoolId: string, resourceId: string): string =>
  `${familyLibraryBase(audience)}/${schoolId}/${resourceId}`;

export interface LibrarySchool {
  schoolId: string;
  schoolName: string;
}

/** The distinct schools of a guardian's children whose links allow academics (a school a child left offers nothing). */
export function schoolsOfChildren(
  children: readonly { permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string; schoolName: string; status?: string }[] }[],
): LibrarySchool[] {
  const seen = new Map<string, LibrarySchool>();
  for (const child of children) {
    if (!child.permissions.canViewAcademics) continue;
    for (const school of activeSchools(child)) if (!seen.has(school.schoolId)) seen.set(school.schoolId, { schoolId: school.schoolId, schoolName: school.schoolName });
  }
  return [...seen.values()];
}
