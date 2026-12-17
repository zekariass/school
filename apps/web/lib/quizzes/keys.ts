/**
 * Query keys of the quiz screens, all under one root and in memory only. What carries an answer key (the teacher's quiz and
 * attempt, the released review) or a student's paper is read with `gcTime: 0` (`QUIZ_SECRET_GC_MS`): it leaves the cache with
 * the screen that asked. Lists without questions are kept three minutes, like the gradebook's.
 */
export const QUIZ_GC_MS = 3 * 60_000;
export const QUIZ_SECRET_GC_MS = 0;

export const qzk = {
  all: ["quizzes"] as const,
  // --- staff
  classAll: (schoolId: string, classId: string) => ["quizzes", schoolId, "class", classId] as const,
  list: (schoolId: string, classId: string) => ["quizzes", schoolId, "class", classId, "list"] as const,
  detail: (schoolId: string, classId: string, quizId: string) => ["quizzes", schoolId, "class", classId, "detail", quizId] as const,
  attempts: (schoolId: string, classId: string, quizId: string) => ["quizzes", schoolId, "class", classId, "attempts", quizId] as const,
  attempt: (schoolId: string, classId: string, quizId: string, attemptId: string) =>
    ["quizzes", schoolId, "class", classId, "attempt", quizId, attemptId] as const,
  // --- student
  cards: (schoolId: string) => ["quizzes", schoolId, "cards"] as const,
  paper: (schoolId: string, quizId: string, attemptId: string) => ["quizzes", schoolId, "paper", quizId, attemptId] as const,
  review: (schoolId: string, quizId: string) => ["quizzes", schoolId, "review", quizId] as const,
  // --- guardian
  childReview: (schoolId: string, quizId: string, studentId: string) => ["quizzes", schoolId, "childReview", quizId, studentId] as const,
};
