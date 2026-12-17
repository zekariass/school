/** Routes of the student's exam screens. Only ids go into a path: never a title, a code, a key or an answer. */
export const STUDENT_EXAMS = "/exams";

export const examPath = (schoolId: string, sittingId: string): string => `/exams/${schoolId}/${sittingId}`;
