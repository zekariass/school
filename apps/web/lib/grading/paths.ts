/**
 * Routes of the results screens. Only ids go into a path (never a name, a mark or a text). The notification `RESULTS_PUBLISHED`
 * opens `/grades/{schoolId}` (the school comes from the notification itself).
 */

/** A student's own results, in every school they belong to. */
export const STUDENT_RESULTS = "/grades";

/** The notification target: one school's results (a student sees their own; a guardian is taken to the family page). */
export const schoolResultsPath = (schoolId: string): string => `/grades/${schoolId}`;

/** A guardian's results page (all children, or one child). */
export const familyResultsPath = (studentId?: string): string => (studentId ? `/family/grades/${studentId}` : "/family/grades");

/** The school administrator's schemes and rubrics, inside the workspace. */
export const workspaceGradingPath = (slug: string): string => `/s/${encodeURIComponent(slug)}/grading`;
