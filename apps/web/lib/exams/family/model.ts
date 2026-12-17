import { familyQuizReviewPath } from "@/lib/quizzes/paths";
import type { FamilyExamCard } from "./queries";

/** Exams of the child that are still to come or open now, soonest first, and those that are over, latest first: by the API's own `state`. */
export function splitExams<T extends Pick<FamilyExamCard, "state" | "opensAt">>(cards: readonly T[]): { upcoming: T[]; past: T[] } {
  const byOpening = (a: T, b: T) => new Date(a.opensAt).getTime() - new Date(b.opensAt).getTime();
  const upcoming = cards.filter((c) => c.state !== "CLOSED").sort(byOpening);
  const past = cards.filter((c) => c.state === "CLOSED").sort((a, b) => byOpening(b, a));
  return { upcoming, past };
}

/** The words for where the child stands: an exam that is over and was never started says so. */
export type AttemptNote = "NOT_STARTED" | "STARTED" | "HANDED_IN" | "MISSED";

export function attemptNote(card: Pick<FamilyExamCard, "attempt" | "state">): AttemptNote {
  if (card.attempt === "NOT_STARTED") return card.state === "CLOSED" ? "MISSED" : "NOT_STARTED";
  return card.attempt;
}

/** The child's results page, offered only when the API says the marks of the exam are published. */
export const examResultsHref = (card: Pick<FamilyExamCard, "resultsPublished">, studentId: string): string | null =>
  card.resultsPublished ? `/family/grades/${studentId}` : null;

/** The released answers of the exam's quiz, offered only when the API says they are open (`reviewAvailable`); the API still decides on the page. */
export const examReviewHref = (card: Pick<FamilyExamCard, "reviewAvailable" | "quizId">, studentId: string, schoolId: string): string | null =>
  card.reviewAvailable ? familyQuizReviewPath(studentId, schoolId, card.quizId) : null;

export const familyExamsPath = (studentId?: string): string => (studentId ? `/family/exams/${studentId}` : "/family/exams");
