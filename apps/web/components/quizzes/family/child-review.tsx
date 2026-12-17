"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { familyExamsPath } from "@/lib/exams/family/model";
import { QUIZ_SECRET_GC_MS, qzk } from "@/lib/quizzes/keys";
import { fetchChildReview } from "@/lib/quizzes/family/queries";
import { ReviewContent } from "../student/review-view";

/**
 * What the API releases of one child's counted attempt, shown exactly as it is: answers, verdicts, points, score and explanations
 * are the API's, nothing is compared, added up, filtered or guessed here. The read is recorded by the API, so it is made once per
 * visit and leaves memory with the screen. A refusal is shown with the API's own sentence (the same one for every missing condition).
 */
export function ChildReviewScreen({ studentId, schoolId, quizId }: { studentId: string; schoolId: string; quizId: string }) {
  const t = useTranslations("family.quizzes.review");
  const query = useQuery({
    queryKey: qzk.childReview(schoolId, quizId, studentId),
    queryFn: () => fetchChildReview(schoolId, quizId, studentId),
    gcTime: QUIZ_SECRET_GC_MS,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
  });
  return (
    <div className="flex flex-col gap-4">
      <Link href={familyExamsPath(studentId)} className="inline-flex min-h-11 items-center self-start text-sm font-semibold text-primary hover:underline">
        {t("backToExams")}
      </Link>
      {query.data ? (
        <ReviewContent review={query.data} viewer="guardian" />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("unavailable"))} onRetry={() => void query.refetch()} />
      ) : (
        <LoadingRows rows={4} />
      )}
    </div>
  );
}
