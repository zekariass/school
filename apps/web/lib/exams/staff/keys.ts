/**
 * Query keys of the staff screens of question banks and online exams, in memory only. What carries a solution (one bank
 * question) is read with `gcTime: 0` (`EXAM_SECRET_GC_MS`); lists, the sitting and the live status are kept three minutes.
 */
export const EXAM_STAFF_GC_MS = 3 * 60_000;
export const EXAM_SECRET_GC_MS = 0;

/** While an exam is open, where the students stand is asked again this often (doubled with the data saver). */
export const STATUS_POLL_MS = 15_000;

/**
 * The scope of the bank screens: a school's id, or this value for the platform-curated banks of the platform console (never a school's
 * id: ids are UUIDs). It stands in the keys where a school's id would, so the two never share a cache entry.
 */
export const PLATFORM_BANK_SCOPE = "platform";
export const isPlatformScope = (scope: string): boolean => scope === PLATFORM_BANK_SCOPE;

export const exk = {
  all: ["exam-staff"] as const,
  // --- question banks
  educationSystems: () => ["exam-staff", PLATFORM_BANK_SCOPE, "education-systems"] as const,
  banks: (schoolId: string) => ["exam-staff", schoolId, "banks"] as const,
  bankList: (schoolId: string) => ["exam-staff", schoolId, "banks", "list"] as const,
  bank: (schoolId: string, bankId: string) => ["exam-staff", schoolId, "banks", "one", bankId] as const,
  questions: (schoolId: string, bankId: string, status: string, difficulty: string) =>
    ["exam-staff", schoolId, "banks", "questions", bankId, status, difficulty] as const,
  question: (schoolId: string, bankId: string, questionId: string) => ["exam-staff", schoolId, "banks", "question", bankId, questionId] as const,
  // --- the sitting of a quiz
  sittingAll: (schoolId: string, quizId: string) => ["exam-staff", schoolId, "sitting", quizId] as const,
  sitting: (schoolId: string, quizId: string) => ["exam-staff", schoolId, "sitting", quizId, "detail"] as const,
  capabilities: (schoolId: string, quizId: string) => ["exam-staff", schoolId, "sitting", quizId, "capabilities"] as const,
  accommodations: (schoolId: string, quizId: string) => ["exam-staff", schoolId, "sitting", quizId, "accommodations"] as const,
  status: (schoolId: string, quizId: string) => ["exam-staff", schoolId, "sitting", quizId, "status"] as const,
  timeline: (schoolId: string, quizId: string, attemptId: string) => ["exam-staff", schoolId, "sitting", quizId, "timeline", attemptId] as const,
  queue: (schoolId: string, quizId: string) => ["exam-staff", schoolId, "sitting", quizId, "queue"] as const,
};
