/** Routes of the student's quiz screens. Only ids go into a path: never a title, an answer or a mark. */
export const STUDENT_QUIZZES = "/quizzes";

export const quizAttemptPath = (schoolId: string, quizId: string, attemptId: string): string => `/quizzes/${schoolId}/${quizId}/attempts/${attemptId}`;

export const quizReviewPath = (schoolId: string, quizId: string): string => `/quizzes/${schoolId}/${quizId}/review`;
