/**
 * Routes of the curriculum screens. Only ids go into a path (never a name, a note or a level): a student's progress is
 * children's data.
 */

/** The platform editor's list and one version's page. */
export const PLATFORM_CURRICULUM = "/platform/curriculum";
export const platformVersionPath = (versionId: string): string => `/platform/curriculum/versions/${versionId}`;

/** A school's curriculum settings page inside its workspace. */
export const schoolCurriculumPath = (slug: string): string => `/s/${encodeURIComponent(slug)}/curriculum`;

/** A guardian's view of the learning progress of all children, or of one child. */
export const familyProgressPath = (studentId?: string): string => (studentId ? `/family/progress/${studentId}` : "/family/progress");

/** The student's own progress. */
export const STUDENT_PROGRESS = "/progress";
