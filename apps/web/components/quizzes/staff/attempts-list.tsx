"use client";

import { RefreshCwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { GradeDialog } from "./grade-dialog";
import { useAttempts } from "./use-quizzes";

/** The attempts of a quiz as the API lists them (by student), with the answers waiting for a teacher. */
export function AttemptsList({ schoolId, classId, quizId, canGrade }: { schoolId: string; classId: string; quizId: string; canGrade: boolean }) {
  const t = useTranslations("school.quizzes.attempts");
  const query = useAttempts(schoolId, classId, quizId);
  const [open, setOpen] = useState<string | null>(null);

  return (
    <div className="flex flex-col gap-3" data-testid="attempts-list">
      <div className="flex items-center justify-between gap-2">
        <h4 className="text-lg font-bold">{t("title")}</h4>
        <Button type="button" variant="outline" onClick={() => void query.refetch()} disabled={query.isFetching}>
          <RefreshCwIcon aria-hidden />
          {t("refresh")}
        </Button>
      </div>
      {query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : query.data.length === 0 ? (
        <EmptyNotice>{t("empty")}</EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-2">
          {query.data.map((attempt) => {
            const running = attempt.status === "IN_PROGRESS";
            return (
              <li key={attempt.id} className="flex flex-wrap items-center gap-3 rounded-xl border bg-card px-3 py-2" data-testid="attempt-row">
                <span className="min-w-0 flex-1">
                  <span className="block font-semibold break-words">{attempt.studentName ?? t("unnamed")}</span>
                  <span className="block text-sm text-muted-foreground">
                    {t("number", { number: attempt.attemptNumber })}
                    {attempt.autoSubmitted ? ` · ${t("auto")}` : ""}
                  </span>
                </span>
                <Badge variant={attempt.status === "GRADED" ? "default" : attempt.status === "SUBMITTED" ? "secondary" : "outline"}>{t(`status.${attempt.status}`)}</Badge>
                {attempt.pendingGrading > 0 && !running ? <span className="text-sm font-semibold">{t("waiting", { count: attempt.pendingGrading })}</span> : null}
                <span className="text-sm">{attempt.score !== undefined && attempt.maxScore !== undefined ? t("score", { score: attempt.score, max: attempt.maxScore }) : t("noScore")}</span>
                {running ? null : (
                  <Button type="button" variant="outline" onClick={() => setOpen(attempt.id)} data-testid="attempt-open">
                    {t(canGrade ? "grade" : "view")}
                  </Button>
                )}
              </li>
            );
          })}
        </ul>
      )}
      {open ? <GradeDialog schoolId={schoolId} classId={classId} quizId={quizId} attemptId={open} canGrade={canGrade} onClose={() => setOpen(null)} /> : null}
    </div>
  );
}
