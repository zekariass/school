/**
 * Routes of the assignment screens. Only ids go into a path (never a title, a name or a text). The assignment page exists
 * three times: inside the school workspace for teachers (the school comes from the workspace), standalone for students and
 * notification links (the school comes from the path) and for a guardian, who also names the child.
 */

/** A teacher's page for one assignment (roster and review), inside the workspace. */
export const workspaceAssignmentPath = (slug: string, assignmentId: string): string => `/s/${encodeURIComponent(slug)}/assignments/${assignmentId}`;

/** The student's own list of work. */
export const STUDENT_WORK = "/assignments";

/** An assignment page for a student, and the target of a notification: `/assignments/{schoolId}/{assignmentId}`. */
export const assignmentPath = (schoolId: string, assignmentId: string): string => `/assignments/${schoolId}/${assignmentId}`;

/** A guardian's work list (all children, or one child). */
export const familyWorkPath = (studentId?: string): string => (studentId ? `/family/assignments/${studentId}` : "/family/assignments");

/** A guardian's page for one child's assignment. */
export const familyAssignmentPath = (studentId: string, schoolId: string, assignmentId: string): string =>
  `/family/assignments/${studentId}/${schoolId}/${assignmentId}`;
