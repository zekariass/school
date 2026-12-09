"use client";

import { GraduationCapIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { errorMessage } from "@/lib/console/errors";
import { isFeatureOff } from "@/lib/grading/view";
import { ResultsTabs } from "./results-tabs";
import { useFamilyPeriodGrades, useFamilyPeriodResults, useFamilyResults } from "./use-grading";

/**
 * What a student or a guardian reads of one child in one school: the results of a period across subjects, the period grades the
 * school published and the results of published assessments, read by term, by subject or newest first (`ResultsTabs`). Everything is shown exactly as
 * the API sent it: nothing is filtered, summed, averaged or ranked here (an average or a rank appears only when the API sent
 * one), and a draft or another child's mark is never part of the answer. `studentId` is the child for a guardian and absent for
 * a student reading their own.
 */
export function ResultsList({ schoolId, studentId, testId }: { schoolId: string; studentId: string | undefined; testId?: string }) {
  const t = useTranslations("family.grading");
  const { query, results } = useFamilyResults(schoolId, studentId);
  const periods = useFamilyPeriodGrades(schoolId, studentId);
  const summaries = useFamilyPeriodResults(schoolId, studentId);

  if (query.isPending) return <LoadingRows rows={3} />;
  if (query.isError)
    return isFeatureOff(query.error) ? (
      <EmptyNotice icon={GraduationCapIcon}>{t("off")}</EmptyNotice>
    ) : (
      <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
    );
  const lines = periods.data ?? [];
  const overall = summaries.data ?? [];
  const nothing = results.length === 0 && lines.length === 0 && overall.length === 0;
  // "Nothing published" is said only once the period results are answered too.
  if (nothing && summaries.isPending) return <LoadingRows rows={3} />;
  if (nothing && !summaries.isError) return <EmptyNotice icon={GraduationCapIcon}>{t("empty")}</EmptyNotice>;

  return (
    <div className="flex flex-col gap-6" data-testid={testId ?? "results-list"}>
      {summaries.isError ? <ErrorNotice message={errorMessage(summaries.error, t("loadFailed"))} onRetry={() => void summaries.refetch()} /> : null}
      <ResultsTabs results={results} lines={lines} overall={overall} />
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}
