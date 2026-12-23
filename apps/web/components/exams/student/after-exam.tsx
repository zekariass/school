"use client";

import { useTranslations } from "next-intl";
import { useQuizCards } from "@/components/quizzes/student/use-student-quizzes";
import { Link } from "@/i18n/navigation";
import { schoolResultsPath } from "@/lib/grading/paths";
import { quizReviewPath } from "@/lib/quizzes/paths";

const linkClass = "inline-flex min-h-11 items-center rounded-full bg-secondary px-5 font-heading text-button font-bold text-secondary-foreground hover:bg-pressed";

/**
 * What follows an exam that is over: marks and released answers are the quiz engine's, shown by its own pages and offered only
 * when the API's quiz card says so (`resultsPublished`, `reviewAvailable`). An exam's quiz appears in that list only once its
 * marks are published.
 */
export function AfterExam({ schoolId, quizId }: { schoolId: string; quizId: string }) {
  const t = useTranslations("family.quizzes");
  const { cards } = useQuizCards(schoolId);
  const quiz = cards.find((candidate) => candidate.quizId === quizId);
  if (!quiz || (!quiz.resultsPublished && !quiz.reviewAvailable)) return null;
  return (
    <div className="flex flex-wrap gap-2">
      {quiz.resultsPublished ? (
        <Link href={schoolResultsPath(schoolId)} className={linkClass}>
          {t("results")}
        </Link>
      ) : null}
      {quiz.reviewAvailable ? (
        <Link href={quizReviewPath(schoolId, quizId)} className={linkClass}>
          {t("seeAnswers")}
        </Link>
      ) : null}
    </div>
  );
}
