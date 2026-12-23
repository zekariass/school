/**
 * The addresses of the certificate screens. They hold ids and the school's slug only: never a name, a text or a language.
 * (The language of a print is the screen's own state.)
 */

export const certificatePath = (schoolId: string, studentId: string, badgeId: string) =>
  `/certificates/${encodeURIComponent(schoolId)}/${encodeURIComponent(studentId)}/${encodeURIComponent(badgeId)}`;

export const classCertificatesPath = (slug: string, classId: string, badgeId?: string) =>
  `/s/${encodeURIComponent(slug)}/classes/${encodeURIComponent(classId)}/certificates${badgeId ? `?badge=${encodeURIComponent(badgeId)}` : ""}`;

export const settingsPath = (slug: string) => `/s/${encodeURIComponent(slug)}/settings`;
