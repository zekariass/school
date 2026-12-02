import type { TimetableCapabilities } from './lessons';

/**
 * Which schools and children the timetable screens offer. Only what the API sent: the person's memberships (`GET /me`), a
 * guardian's children (`GET /me/children`) and each school's `GET .../timetable/capabilities`. A school whose capabilities say
 * `enabled: false` (the default: the timetable ships off), or whose answer is an error, is not offered at all.
 */

export interface SchoolRef {
  readonly id: string;
  readonly name: string;
}

export interface TimetableSchool extends SchoolRef {
  readonly timeZone: string;
  readonly canManage: boolean;
}

export interface ChildRef {
  readonly studentId: string;
  /** Short name for chips. */
  readonly name: string;
  /** The link allows viewing academics: without it the API answers 404 `timetable.student_not_found`. */
  readonly canViewAcademics: boolean;
  readonly schools: readonly SchoolRef[];
  /** The child's classes with their school (empty unless the link allows academics). */
  readonly classes: readonly { readonly classId: string; readonly schoolId: string }[];
}

export interface MembershipRef {
  readonly schoolId: string;
  readonly schoolName?: string | undefined;
}

const dedupe = (schools: readonly SchoolRef[]): SchoolRef[] => [...new Map(schools.map((school) => [school.id, school])).values()];

/** The children a guardian can look at: those whose link allows academics. */
export const viewableChildren = (children: readonly ChildRef[]): ChildRef[] => children.filter((child) => child.canViewAcademics);

/**
 * The schools worth asking about. A guardian is offered the schools of the children they may see lessons of; everybody else the
 * schools they belong to. Duplicates are dropped, the order is the order given.
 */
export function candidateSchools(role: 'guardian' | 'other', memberships: readonly MembershipRef[], children: readonly ChildRef[]): SchoolRef[] {
  if (role === 'guardian') return dedupe(viewableChildren(children).flatMap((child) => child.schools));
  return dedupe(memberships.map((membership) => ({ id: membership.schoolId, name: membership.schoolName ?? '' })));
}

/** The candidates whose capabilities say the timetable is on. */
export function enabledSchools(candidates: readonly SchoolRef[], capabilities: ReadonlyMap<string, TimetableCapabilities | undefined>): TimetableSchool[] {
  const result: TimetableSchool[] = [];
  for (const school of candidates) {
    const caps = capabilities.get(school.id);
    if (caps?.enabled === true) result.push({ ...school, timeZone: caps.timeZone, canManage: caps.canManage });
  }
  return result;
}

/** The school asked for when it is one of the offered ones, else the first. */
export function chooseSchool<T extends SchoolRef>(schools: readonly T[], wanted: string | null | undefined): T | null {
  return schools.find((school) => school.id === wanted) ?? schools[0] ?? null;
}

/** The children (viewable ones) of a school. */
export const childrenAt = (children: readonly ChildRef[], schoolId: string): ChildRef[] =>
  viewableChildren(children).filter((child) => child.schools.some((school) => school.id === schoolId));

/** The child asked for when it is one of the offered ones, else the first. */
export function chooseChild(children: readonly ChildRef[], wanted: string | null | undefined): ChildRef | null {
  return children.find((child) => child.studentId === wanted) ?? children[0] ?? null;
}

/**
 * The school of a class that is not named in the link: one of the person's own classes first, then a child's. A notification
 * carries `data.schoolId`, but a link from elsewhere may not.
 */
export function schoolOfClass(
  classId: string,
  mine: readonly { id: string; schoolId: string }[],
  children: readonly ChildRef[],
): string | null {
  const own = mine.find((cls) => cls.id === classId);
  if (own) return own.schoolId;
  for (const child of children) {
    const hit = child.classes.find((cls) => cls.classId === classId);
    if (hit) return hit.schoolId;
  }
  return null;
}

/** The shape of a guardian's child (`GET /me/children`) that this module reads. */
export interface ChildLike {
  readonly studentId: string;
  readonly givenName: string;
  readonly displayName: string;
  readonly permissions: { readonly canViewAcademics: boolean };
  readonly schools: readonly { readonly schoolId: string; readonly schoolName: string; readonly classes: readonly { readonly classId: string }[] }[];
}

export function toChildRefs(children: readonly ChildLike[]): ChildRef[] {
  return children.map((child) => ({
    studentId: child.studentId,
    name: child.givenName || child.displayName,
    canViewAcademics: child.permissions.canViewAcademics,
    schools: child.schools.map((school) => ({ id: school.schoolId, name: school.schoolName })),
    classes: child.schools.flatMap((school) => school.classes.map((cls) => ({ classId: cls.classId, schoolId: school.schoolId }))),
  }));
}
