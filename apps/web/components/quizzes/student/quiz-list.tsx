"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ClipboardCheckIcon, RefreshCwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { schoolResultsPath } from "@/lib/grading/paths";
import { qzk } from "@/lib/quizzes/keys";
import { quizAttemptPath, quizReviewPath } from "@/lib/quizzes/paths";
import { isQuizOff } from "@/lib/quizzes/student/errors";
import { startAttempt } from "@/lib/quizzes/student/queries";
import type { QuizCard } from "@/lib/quizzes/student/types";
import { useQuizCards } from "./use-student-quizzes";

export interface QuizSchool {
  schoolId: string;
  schoolName: string;
}

/** "My quizzes": the cards the API sends for each of the student's schools. */
export function StudentQuizzes({ schools }: { schools: readonly QuizSchool[] }) {
  const t = useTranslations("family.quizzes");
  const [schoolId, setSchoolId] = useState(schools[0]?.schoolId ?? "");
  const school = schools.find((s) => s.schoolId === schoolId) ?? schools[0];
  if (!school) return <EmptyNotice>{t("empty")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-6" data-testid="student-quizzes">
      <header className="flex flex-col gap-1">
        <h1 className="text-3xl font-bold">{t("title")}</h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {schools.length > 1 ? (
        <SelectField label={t("school")} value={school.schoolId} onChange={setSchoolId} options={schools.map((s) => ({ value: s.schoolId, label: s.schoolName }))} className="max-w-sm" />
      ) : (
        <p className="text-sm font-medium text-muted-foreground">{school.schoolName}</p>
      )}
      <QuizCardList key={school.schoolId} schoolId={school.schoolId} />
    </div>
  );
}

/**
 * Which buttons a card has comes from the card alone: `canStart`, `inProgressAttemptId`, `reviewAvailable` and
 * `resultsPublished`. Starting asks first; the same `clientOpId` is sent while the same start is retried.
 */
export function QuizCardList({ schoolId }: { schoolId: string }) {
  const t = useTranslations("family.quizzes");
  const router = useRouter();
  const queryClient = useQueryClient();
  const { query, cards } = useQuizCards(schoolId);
  const [starting, setStarting] = useState<QuizCard | null>(null);
  const [error, setError] = useState<string | null>(null);
  const operations = useRef(new Map<string, string>());

  const start = useMutation({
    gcTime: 0,
    mutationFn: async (quizId: string) => {
      const clientOpId = operations.current.get(quizId) ?? newIdempotencyKey();
      operations.current.set(quizId, clientOpId);
      const attempt = await startAttempt(schoolId, quizId, clientOpId);
      operations.current.delete(quizId);
      return { quizId, attemptId: attempt.attemptId };
    },
    onSuccess: ({ quizId, attemptId }) => {
      setStarting(null);
      void queryClient.invalidateQueries({ queryKey: qzk.cards(schoolId) });
      router.push(quizAttemptPath(schoolId, quizId, attemptId));
    },
    onError: (caught) => {
      setError(errorMessage(caught, t("startFailed")));
      void queryClient.invalidateQueries({ queryKey: qzk.cards(schoolId) });
    },
  });

  if (query.isPending) return <LoadingRows rows={3} />;
  if (query.isError && isQuizOff(query.error)) return <EmptyNotice icon={ClipboardCheckIcon}>{t("off")}</EmptyNotice>;
  if (query.isError && cards.length === 0) return <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />;

  return (
    <div className="flex flex-col gap-3">
      <div className="flex justify-end">
        <Button type="button" variant="outline" onClick={() => void query.refetch()} disabled={query.isFetching}>
          <RefreshCwIcon aria-hidden />
          {t("refresh")}
        </Button>
      </div>
      {cards.length === 0 ? (
        <EmptyNotice icon={ClipboardCheckIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-3">
          {cards.map((card) => (
            <Card
              key={card.quizId}
              schoolId={schoolId}
              card={card}
              onStart={() => {
                setError(null);
                setStarting(card);
              }}
            />
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />

      {starting ? (
        <ConfirmDialog
          title={t("startConfirm.title")}
          description={`${starting.timeLimitMinutes ? t("startConfirm.timed", { minutes: starting.timeLimitMinutes }) : t("startConfirm.untimed")} ${t("attemptsUsed", { used: starting.attemptsUsed, allowed: starting.attemptsAllowed })}`}
          confirmLabel={t("startConfirm.confirm")}
          destructive={false}
          pending={start.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            start.mutate(starting.quizId);
          }}
          onClose={() => setStarting(null)}
        />
      ) : null}
    </div>
  );
}

function Card({ schoolId, card, onStart }: { schoolId: string; card: QuizCard; onStart: () => void }) {
  const t = useTranslations("family.quizzes");
  const formatInstant = useFormatInstant();
  const linkClass = "inline-flex min-h-11 items-center rounded-full border px-4 text-sm font-semibold hover:bg-accent";
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4 shadow-sm" data-testid="quiz-card">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <h2 className="text-lg font-bold break-words">{card.title}</h2>
          {card.subjectName ? <p className="text-sm text-muted-foreground">{card.subjectName}</p> : null}
        </div>
        <Badge variant={card.state === "OPEN" ? "default" : "outline"} data-testid="quiz-card-state">
          {t(`state.${card.state}`)}
        </Badge>
      </div>
      <ul className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
        {card.opensAt ? <li>{t("opens", { time: formatInstant(card.opensAt) })}</li> : null}
        {card.closesAt ? <li>{t("closes", { time: formatInstant(card.closesAt) })}</li> : null}
        <li>{card.timeLimitMinutes ? t("timeLimit", { minutes: card.timeLimitMinutes }) : t("noLimit")}</li>
        <li>{t("attemptsUsed", { used: card.attemptsUsed, allowed: card.attemptsAllowed })}</li>
      </ul>
      <div className="flex flex-wrap gap-2">
        {card.inProgressAttemptId ? (
          <Link href={quizAttemptPath(schoolId, card.quizId, card.inProgressAttemptId)} className={`${linkClass} border-primary bg-primary text-primary-foreground hover:bg-primary/90`} data-testid="quiz-continue">
            {t("continue")}
          </Link>
        ) : null}
        {card.canStart ? (
          <Button type="button" className="min-h-11" onClick={onStart} data-testid="quiz-start">
            {t("start")}
          </Button>
        ) : null}
        {card.reviewAvailable ? (
          <Link href={quizReviewPath(schoolId, card.quizId)} className={linkClass} data-testid="quiz-review-link">
            {t("seeAnswers")}
          </Link>
        ) : null}
        {card.resultsPublished ? (
          <Link href={schoolResultsPath(schoolId)} className={linkClass}>
            {t("results")}
          </Link>
        ) : null}
      </div>
    </li>
  );
}
