"use client";

import { ClipboardCheckIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import type { QuizSummary } from "@/lib/quizzes/staff/types";
import type { AcademicPeriod, Subject } from "@/lib/school/queries";
import { QuizDetailView } from "./quiz-detail";
import { QuizSettingsDialog } from "./settings-dialog";
import { useQuizList } from "./use-quizzes";

/**
 * The quizzes of a class on its Grades tab: the list the API lets this person see, and one quiz at a time. Which quiz is open
 * is kept in component state, not in the address. `canCreate` is offered to the same people as "New assessment"; the API
 * decides.
 */
export function QuizzesView({
  classId,
  subjects,
  periods,
  subjectId,
  periodId,
  canCreate,
  onShowAssessments,
  onDirtyChange,
}: {
  classId: string;
  subjects: readonly Subject[];
  periods: readonly AcademicPeriod[];
  /** The tab's filters: what a new quiz starts with. */
  subjectId: string;
  periodId: string;
  canCreate: boolean;
  onShowAssessments: () => void;
  onDirtyChange: (dirty: boolean) => void;
}) {
  const t = useTranslations("school.quizzes");
  const { school } = useSchool();
  const { query, quizzes } = useQuizList(school.id, classId);
  const [selected, setSelected] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);

  if (selected) {
    return (
      <QuizDetailView
        key={selected}
        schoolId={school.id}
        classId={classId}
        quizId={selected}
        subjects={subjects}
        periods={periods}
        onBack={() => setSelected(null)}
        onShowAssessments={onShowAssessments}
        onDirtyChange={onDirtyChange}
      />
    );
  }

  const newButton = canCreate ? (
    <Button type="button" onClick={() => setCreating(true)} data-testid="quiz-new">
      <PlusIcon aria-hidden />
      {t("new")}
    </Button>
  ) : null;

  return (
    <div className="flex flex-col gap-4" data-testid="quizzes-view">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-muted-foreground">{t("help")}</p>
        {newButton}
      </div>
      {query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError && quizzes.length === 0 ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : quizzes.length === 0 ? (
        <EmptyNotice icon={ClipboardCheckIcon} action={newButton}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        <>
          <ul className="grid gap-3 md:grid-cols-2">
            {quizzes.map((quiz) => (
              <QuizRow
                key={quiz.id}
                quiz={quiz}
                subjectName={subjects.find((s) => s.id === quiz.subjectId)?.name}
                timeZone={school.timezone}
                onOpen={() => setSelected(quiz.id)}
              />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </>
      )}
      {creating ? (
        <QuizSettingsDialog
          schoolId={school.id}
          classId={classId}
          timeZone={school.timezone}
          subjects={subjects}
          periods={periods}
          defaultSubjectId={subjectId}
          defaultPeriodId={periodId}
          onClose={() => setCreating(false)}
          onCreated={setSelected}
        />
      ) : null}
    </div>
  );
}

function QuizRow({ quiz, subjectName, timeZone, onOpen }: { quiz: QuizSummary; subjectName: string | undefined; timeZone: string; onOpen: () => void }) {
  const t = useTranslations("school.quizzes");
  const formatInstant = useFormatInstant(timeZone);
  return (
    <li>
      <button
        type="button"
        onClick={onOpen}
        data-testid="quiz-row"
        className="flex min-h-11 w-full flex-col gap-2 rounded-md border bg-card p-4 text-start transition-colors hover:bg-accent/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
      >
        <span className="flex flex-wrap items-center gap-2">
          <Badge variant={quiz.status === "PUBLISHED" ? "success" : "outline"}>{t(`status.${quiz.status}`)}</Badge>
          {quiz.closed ? <Badge variant="info">{t("status.closed")}</Badge> : null}
        </span>
        <span className="text-lg font-bold break-words">{quiz.title}</span>
        {subjectName ? <span className="text-sm text-muted-foreground">{subjectName}</span> : null}
        <span className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
          <span>{t("row.questions", { count: quiz.questionCount })}</span>
          <span>{t("row.attempts", { count: quiz.attempts.total })}</span>
          {quiz.attempts.submitted > 0 ? <span className="font-semibold">{t("row.waiting", { count: quiz.attempts.submitted })}</span> : null}
          {quiz.closesAt && !quiz.closed ? <span>{t("row.closes", { time: formatInstant(quiz.closesAt) })}</span> : null}
        </span>
      </button>
    </li>
  );
}
