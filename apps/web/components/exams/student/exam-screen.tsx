"use client";

import { useQueryClient } from "@tanstack/react-query";
import { CheckCircle2Icon, LockIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { lazy, Suspense, useCallback, useEffect, useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { qzk } from "@/lib/quizzes/keys";
import { examDeviceKeys } from "@/lib/exams/student/device-keys";
import { liveExams, type LiveExam } from "@/lib/exams/student/live";
import { openExamRun } from "@/lib/exams/student/open";
import { isExamGone, isExamsOff } from "@/lib/exams/student/errors";
import type { ExamEndReason } from "@/lib/exams/student/model";
import { STUDENT_EXAMS } from "@/lib/exams/student/paths";
import { examKeys } from "@/lib/exams/student/queries";
import { ExamIntro, type Started } from "./exam-intro";
import { useExamCards } from "./use-exams";

/** The paper is loaded when an exam is started. It is asked for from the introduction, so a start never waits for it. */
const loadRunner = () => import("./exam-runner");
const ExamRunner = lazy(() => loadRunner().then((m) => ({ default: m.ExamRunner })));

type Phase = { kind: "intro" } | { kind: "running"; exam: LiveExam } | { kind: "ended"; reason: ExamEndReason };

const backClass = "inline-flex min-h-11 items-center self-start text-sm font-semibold text-primary hover:underline";

/**
 * One exam of the student: the introduction, the paper while it runs, and a closing note. The address carries ids only. The
 * paper, the answers and the access code are state of these components; nothing of them is a query, stored or logged.
 */
export function ExamScreen({ userId, schoolId, sittingId }: { userId: string; schoolId: string; sittingId: string }) {
  const t = useTranslations("family.exams");
  const tq = useTranslations("family.quizzes.attempt");
  const locale = useLocale();
  const queryClient = useQueryClient();
  // A run that is still live in this tab is taken up again, with what it holds: never a second one beside it.
  const [phase, setPhase] = useState<Phase>(() => {
    const exam = liveExams.get(userId, sittingId);
    return exam ? { kind: "running", exam } : { kind: "intro" };
  });
  const { query, cards } = useExamCards(schoolId);
  const card = cards.find((candidate) => candidate.sittingId === sittingId);
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = query;

  // The list is paged: look further until this exam is found.
  useEffect(() => {
    if (!card && hasNextPage && !isFetchingNextPage) void fetchNextPage();
  }, [card, hasNextPage, isFetchingNextPage, fetchNextPage]);

  useEffect(() => {
    void loadRunner();
  }, []);

  // A device key left by a reload leaves the tab's storage as soon as this page is open.
  useEffect(() => {
    examDeviceKeys().claim(userId, sittingId);
  }, [userId, sittingId]);

  const refreshLists = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: examKeys.cards(schoolId) });
    void queryClient.invalidateQueries({ queryKey: examKeys.capabilities(schoolId) });
    void queryClient.invalidateQueries({ queryKey: qzk.cards(schoolId) });
  }, [queryClient, schoolId]);

  const ended = useCallback(
    (reason: ExamEndReason) => {
      setPhase({ kind: "ended", reason });
      // Without this student's sign-in nothing is read again here.
      if (reason !== "signIn") refreshLists();
    },
    [refreshLists],
  );

  const started = ({ session, receivedAt, deviceKey }: Started, accessCodeRequired: boolean) => {
    const texts = {
      saveFailed: tq("save.failed"),
      pageFailed: t("run.pageFailed"),
      submitFailed: t("run.submitFailed"),
      submitUnconfirmed: t("run.submitUnconfirmed"),
      signedOut: t("run.signedOut"),
    };
    setPhase({ kind: "running", exam: openExamRun({ userId, schoolId, sittingId, deviceKey, session, receivedAt, accessCodeRequired, texts }) });
  };

  const left = useCallback(() => {
    setPhase({ kind: "intro" });
    refreshLists();
  }, [refreshLists]);

  if (phase.kind === "running") {
    return (
      <Suspense fallback={<LoadingRows rows={4} />}>
        <ExamRunner exam={phase.exam} onEnded={ended} onLeft={left} />
      </Suspense>
    );
  }

  if (phase.kind === "ended" && phase.reason === "signIn") {
    return (
      <div role="alert" className="flex flex-col items-center gap-3 rounded-3xl border bg-card px-6 py-10 text-center" data-testid="exam-sign-in">
        <LockIcon aria-hidden className="size-10 text-primary" />
        <h1 className="text-2xl font-bold">{t("ended.signInTitle")}</h1>
        <p>{t("ended.signInBody")}</p>
        <Button
          type="button"
          className="min-h-11"
          onClick={() => {
            // A full load: the server reads whoever is signed in now, and this tab's memory of the exam is gone.
            // eslint-disable-next-line @next/next/no-location-assign-relative-destination
            window.location.assign(`/${locale}/sign-in`);
          }}
        >
          {t("ended.signInAgain")}
        </Button>
      </div>
    );
  }

  if (phase.kind === "ended") {
    return (
      <div role="status" className="flex flex-col items-center gap-3 rounded-3xl border bg-card px-6 py-10 text-center" data-testid="exam-ended">
        <CheckCircle2Icon aria-hidden className="size-10 text-primary" />
        <h1 className="text-2xl font-bold">{t(`ended.${phase.reason}Title`)}</h1>
        {card ? <p className="font-semibold break-words">{card.title}</p> : null}
        {phase.reason === "submitted" ? null : <p>{t(phase.reason === "unavailable" ? "ended.unavailableBody" : "ended.savedBody")}</p>}
        {phase.reason === "unavailable" ? null : <p className="text-sm text-muted-foreground">{t("ended.marksLater")}</p>}
        <Link href={STUDENT_EXAMS} className={backClass}>
          {t("back")}
        </Link>
      </div>
    );
  }

  const gone = (
    <EmptyNotice icon={LockIcon}>{t("gone")}</EmptyNotice>
  );
  return (
    <div className="flex flex-col gap-4">
      <Link href={STUDENT_EXAMS} className={backClass}>
        {t("back")}
      </Link>
      {card ? (
        <ExamIntro
          userId={userId}
          schoolId={schoolId}
          card={card}
          onStarted={(result) => started(result, card.accessCodeRequired)}
          onRefresh={refreshLists}
        />
      ) : query.isError && (isExamGone(query.error) || isExamsOff(query.error)) ? (
        gone
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : query.isPending || hasNextPage ? (
        <LoadingRows rows={4} />
      ) : (
        gone
      )}
    </div>
  );
}
