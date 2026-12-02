/**
 * A child's school that marked the child TRANSFERRED (M35, D39) is a status only: the school stays in the child's list with
 * `status: "TRANSFERRED"`, the day the child left and no classes, and the family screens offer nothing of that school
 * (no points, attendance, timetable, work, portfolio or messages). Pure helpers, shared by those screens; the API stays the
 * authority (it answers 404 for a transferred enrolment's own data).
 */

export interface SchoolStatusLike {
  status?: string;
}

export const TRANSFERRED = "TRANSFERRED";

export const isTransferredSchool = (school: SchoolStatusLike): boolean => school.status === TRANSFERRED;

/** The schools whose features the family may open: everything but a transferred one. */
export function activeSchools<S extends SchoolStatusLike>(child: { schools: readonly S[] }): S[] {
  return child.schools.filter((s) => !isTransferredSchool(s));
}

/** The schools that marked the child transferred (for the notice). */
export function transferredSchools<S extends SchoolStatusLike>(child: { schools: readonly S[] }): S[] {
  return child.schools.filter(isTransferredSchool);
}

/** The child with only the schools whose features may be offered. */
export function withActiveSchools<S extends SchoolStatusLike, C extends { schools: readonly S[] }>(child: C): C {
  return { ...child, schools: activeSchools(child) };
}
