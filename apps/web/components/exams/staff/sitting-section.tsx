"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CalendarClockIcon, PencilIcon, XCircleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { GradeDialog } from "@/components/quizzes/staff/grade-dialog";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { exk } from "@/lib/exams/staff/keys";
import { queueRows, sittingActions } from "@/lib/exams/staff/sitting-form";
import { cancelSitting } from "@/lib/exams/staff/sitting-queries";
import type { Sitting } from "@/lib/exams/staff/types";
import { gk } from "@/lib/grading/queries";
import { qzk } from "@/lib/quizzes/keys";
import { AccessCodeControls } from "./access-code";
import { Accommodations } from "./accommodations";
import { LiveStatusPanel } from "./live-status";
import { SittingDialog } from "./sitting-dialog";
import { useGradingQueue, useLiveStatus } from "./use-sitting";

interface Props {
  schoolId: string;
  classId: string;
  quizId: string;
  timeZone: string;
  /** `null`: the quiz has no sitting. */
  sitting: Sitting | null;
  /** A draft quiz this person may write: it can be scheduled (the API decides who manages the sitting). */
  canSchedule: boolean;
  /** Questions are there and saved. */
  ready: boolean;
  /** Marks of this quiz may still be changed by this person. */
  canGrade: boolean;
}

/**
 * The online exam of a quiz. Closing it early, releasing the answers, sending scores to the gradebook and publishing are the
 * quiz's own steps, on the page around this. Buttons follow the sitting's `canManage` and `state`.
 */
export function SittingSection({ schoolId, classId, quizId, timeZone, sitting, canSchedule, ready, canGrade }: Props) {
  const t = useTranslations("school.exams");
  const [scheduling, setScheduling] = useState(false);

  if (!sitting) {
    if (!canSchedule) return null;
    return (
      <section aria-labelledby="exam-offer" className="flex flex-col gap-2 rounded-2xl border border-dashed p-4" data-testid="sitting-offer">
        <h4 id="exam-offer" className="text-lg font-bold">
          {t("offer.title")}
        </h4>
        <p className="text-sm text-muted-foreground">{t("offer.body")}</p>
        <Button type="button" variant="outline" className="self-start" disabled={!ready} onClick={() => setScheduling(true)} data-testid="sitting-schedule">
          <CalendarClockIcon aria-hidden />
          {t("offer.action")}
        </Button>
        {ready ? null : <p className="text-sm text-muted-foreground">{t("offer.needsQuestions")}</p>}
        {scheduling ? <SittingDialog schoolId={schoolId} classId={classId} quizId={quizId} timeZone={timeZone} onClose={() => setScheduling(false)} /> : null}
      </section>
    );
  }
  return <SittingPanel schoolId={schoolId} classId={classId} quizId={quizId} sitting={sitting} canGrade={canGrade} />;
}

export function SittingPanel({ schoolId, classId, quizId, sitting, canGrade }: { schoolId: string; classId: string; quizId: string; sitting: Sitting; canGrade: boolean }) {
  const t = useTranslations("school.exams");
  const queryClient = useQueryClient();
  const formatInstant = useFormatInstant(sitting.timeZone);
  const can = sittingActions(sitting);
  const [action, setAction] = useState<"edit" | "cancel" | null>(null);
  const [grading, setGrading] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const status = useLiveStatus(schoolId, classId, quizId);
  const queue = useGradingQueue(schoolId, classId, quizId, sitting.state !== "SCHEDULED");
  const rows = queueRows(queue.data ?? []);
  // The exam opened or closed since the sitting was read: read it again, so that the buttons follow.
  const liveState = status.data?.state;
  useEffect(() => {
    if (liveState && liveState !== sitting.state) void queryClient.invalidateQueries({ queryKey: exk.sitting(schoolId, quizId) });
  }, [liveState, sitting.state, queryClient, schoolId, quizId]);

  const cancel = useMutation({
    gcTime: 0,
    mutationFn: () => cancelSitting(schoolId, classId, quizId),
    onSuccess: async () => {
      toast.success(t("cancelled"));
      setAction(null);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: exk.sittingAll(schoolId, quizId) }),
        queryClient.invalidateQueries({ queryKey: qzk.classAll(schoolId, classId) }),
        queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) }),
      ]);
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <section aria-labelledby="exam-sitting" className="flex flex-col gap-4 rounded-2xl border bg-card/50 p-4" data-testid="sitting-panel">
      <div className="flex flex-wrap items-center gap-2">
        <h4 id="exam-sitting" className="me-auto text-lg font-bold">
          {t("title")}
        </h4>
        <Badge variant={sitting.state === "OPEN" ? "default" : "outline"} data-testid="sitting-state">
          {t(`state.${sitting.state}`)}
        </Badge>
      </div>
      <dl className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-3">
        {(
          [
            [t("facts.opens"), formatInstant(sitting.opensAt)],
            [t("facts.closes"), formatInstant(sitting.closesAt)],
            [t("facts.duration"), t("facts.minutes", { minutes: sitting.durationMinutes })],
            [t("facts.release"), t(`schedule.releaseOption.${sitting.resultsRelease}`)],
            [t("facts.devices"), t(sitting.singleDevice ? "facts.oneDevice" : "facts.anyDevice")],
            [t("facts.network"), sitting.allowedNetworks.length ? t("facts.restricted") : t("facts.anywhere")],
          ] as const
        ).map(([label, value]) => (
          <div key={label} className="flex flex-col">
            <dt className="text-muted-foreground">{label}</dt>
            <dd className="font-semibold break-words">{value}</dd>
          </div>
        ))}
      </dl>
      {can.change ? (
        <div className="flex flex-wrap gap-2">
          <Button type="button" variant="outline" onClick={() => setAction("edit")} data-testid="sitting-edit">
            <PencilIcon aria-hidden />
            {t("edit")}
          </Button>
          <Button
            type="button"
            variant="outline"
            onClick={() => {
              setError(null);
              setAction("cancel");
            }}
            data-testid="sitting-cancel"
          >
            <XCircleIcon aria-hidden />
            {t("cancel")}
          </Button>
        </div>
      ) : null}
      {can.newCode ? <AccessCodeControls schoolId={schoolId} classId={classId} quizId={quizId} codeSet={sitting.accessCodeSet} canCreate={can.newCode} canRemove={can.removeCode} /> : null}
      {can.accommodations ? <Accommodations schoolId={schoolId} classId={classId} quizId={quizId} students={status.data?.students ?? []} canAdd={can.addTime} /> : null}

      <LiveStatusPanel
        schoolId={schoolId}
        classId={classId}
        quizId={quizId}
        timeZone={sitting.timeZone}
        status={status.data}
        fetching={status.isFetching}
        error={status.error}
        onRefresh={() => void status.refetch()}
      />

      {rows.length > 0 ? (
        <section aria-labelledby="exam-queue" className="flex flex-col gap-2" data-testid="grading-queue">
          <h5 id="exam-queue" className="font-bold">
            {t("queue.title")}
          </h5>
          <ul className="flex flex-col gap-2">
            {rows.map((row) => (
              <li key={row.attemptId} className="flex flex-wrap items-center gap-3 rounded-xl border bg-card px-3 py-2">
                <span className="min-w-0 flex-1 font-semibold break-words">{row.studentName ?? t("live.unnamed")}</span>
                {row.waiting ? <span className="text-sm font-semibold">{t("queue.waiting", { count: row.waiting })}</span> : null}
                {row.toCheck ? <span className="text-sm text-muted-foreground">{t("queue.toCheck", { count: row.toCheck })}</span> : null}
                <Button type="button" variant="outline" size="sm" onClick={() => setGrading(row.attemptId)}>
                  {t(canGrade ? "queue.mark" : "queue.view")}
                </Button>
              </li>
            ))}
          </ul>
        </section>
      ) : null}

      {action === "edit" ? <SittingDialog schoolId={schoolId} classId={classId} quizId={quizId} timeZone={sitting.timeZone} sitting={sitting} onClose={() => setAction(null)} /> : null}
      {action === "cancel" ? (
        <ConfirmDialog
          title={t("cancelTitle")}
          description={t("cancelBody")}
          confirmLabel={t("cancel")}
          pending={cancel.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            cancel.mutate();
          }}
          onClose={() => setAction(null)}
        />
      ) : null}
      {grading ? (
        <GradeDialog
          schoolId={schoolId}
          classId={classId}
          quizId={quizId}
          attemptId={grading}
          canGrade={canGrade}
          onClose={() => {
            setGrading(null);
            void queryClient.invalidateQueries({ queryKey: exk.queue(schoolId, quizId) });
          }}
        />
      ) : null}
    </section>
  );
}
