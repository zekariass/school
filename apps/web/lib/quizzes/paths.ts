/** Routes of the student's quiz screens. Only ids go into a path: never a title, an answer or a mark. */
export const STUDENT_QUIZZES = "/quizzes";

export const quizAttemptPath = (schoolId: string, quizId: string, attemptId: string): string => `/quizzes/${schoolId}/${quizId}/attempts/${attemptId}`;

export const quizReviewPath = (schoolId: string, quizId: string): string => `/quizzes/${schoolId}/${quizId}/review`;

/** A guardian's page for the released answers of one child's quiz or exam. Ids only. */
export const familyQuizReviewPath = (studentId: string, schoolId: string, quizId: string): string => `/family/quizzes/${studentId}/${schoolId}/${quizId}/review`;
