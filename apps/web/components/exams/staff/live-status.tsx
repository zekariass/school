"use client";

import { ActivityIcon, CheckCircle2Icon, CircleDashedIcon, PenLineIcon, RefreshCwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { StatTile } from "@/components/school/stat-tile";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import { errorMessage } from "@/lib/console/errors";
import { summarizeStatus } from "@/lib/exams/staff/sitting-form";
import type { LiveStatus, StudentStatus } from "@/lib/exams/staff/types";
import { useTimeline } from "./use-sitting";

/**
 * Where every student stands, by name, with how often the exam screen was left or lost its connection. The counts are context
 * for a conversation: nothing here scores or judges them.
 */
export function LiveStatusPanel({
  schoolId,
  classId,
  quizId,
  timeZone,
  status,
  fetching,
  error,
  onRefresh,
}: {
  schoolId: string;
  classId: string;
  quizId: string;
  timeZone: string;
  status: LiveStatus | undefined;
  fetching: boolean;
  error: unknown;
  onRefresh: () => void;
}) {
  const t = useTranslations("school.exams.live");
  const formatInstant = useFormatInstant(timeZone);
  const [open, setOpen] = useState<StudentStatus | null>(null);
  const counts = summarizeStatus(status?.students ?? []);

  return (
    <section aria-labelledby="exam-live" className="flex flex-col gap-3" data-testid="live-status">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h5 id="exam-live" className="font-bold">
          {t("title")}
        </h5>
        <Button type="button" variant="outline" size="sm" onClick={onRefresh} disabled={fetching}>
          <RefreshCwIcon aria-hidden />
          {t("refresh")}
        </Button>
      </div>
      {!status ? (
        error ? (
          <ErrorNotice message={errorMessage(error, t("loadFailed"))} onRetry={onRefresh} />
        ) : (
          <LoadingRows rows={3} />
        )
      ) : (
        <>
          <div className="grid gap-2 sm:grid-cols-3" role="status">
            <StatTile icon={CircleDashedIcon} tone="sky" value={counts.notStarted} label={t("state.NOT_STARTED")} />
            <StatTile icon={PenLineIcon} tone="sunshine" value={counts.running} label={t("state.IN_PROGRESS")} />
            <StatTile icon={CheckCircle2Icon} tone="meadow" value={counts.handedIn} label={t("handedIn")} />
          </div>
          <ul className="flex flex-col gap-2">
            {status.students.map((student) => {
              const s = student.signals;
              return (
                <li key={student.studentId} className="flex flex-wrap items-center gap-3 rounded-xl border bg-card px-3 py-2" data-testid="live-row">
                  <span className="min-w-0 flex-1">
                    <span className="block font-semibold break-words">{student.studentName ?? t("unnamed")}</span>
                    {student.state === "NOT_STARTED" ? null : (
                      <span className="block text-sm text-muted-foreground">
                        {t("answered", { count: student.answeredCount, total: status.questionCount })}
                        {student.state === "IN_PROGRESS" && student.deadlineAt ? ` · ${t("ends", { time: formatInstant(student.deadlineAt) })}` : ""}
                        {student.submittedAt ? ` · ${t("submitted", { time: formatInstant(student.submittedAt) })}` : ""}
                        {student.autoSubmitted ? ` · ${t("auto")}` : ""}
                      </span>
                    )}
                    {s.focusLost + s.offline + s.deviceChanged + s.lateSubmitRefused > 0 ? (
                      <span className="block text-sm">
                        {[
                          s.focusLost ? t("signals.focusLost", { count: s.focusLost }) : null,
                          s.offline ? t("signals.offline", { count: s.offline }) : null,
                          s.deviceChanged ? t("signals.deviceChanged", { count: s.deviceChanged }) : null,
                          s.lateSubmitRefused ? t("signals.late", { count: s.lateSubmitRefused }) : null,
                        ]
                          .filter(Boolean)
                          .join(" · ")}
                      </span>
                    ) : null}
                  </span>
                  <Badge variant={student.state === "IN_PROGRESS" ? "default" : student.state === "NOT_STARTED" ? "outline" : "secondary"}>{t(`state.${student.state}`)}</Badge>
                  {student.attemptId ? (
                    <Button type="button" variant="ghost" size="sm" onClick={() => setOpen(student)} data-testid="timeline-open">
                      <ActivityIcon aria-hidden />
                      {t("timeline")}
                    </Button>
                  ) : null}
                </li>
              );
            })}
          </ul>
        </>
      )}
      {open?.attemptId ? (
        <TimelineDialog
          schoolId={schoolId}
          classId={classId}
          quizId={quizId}
          attemptId={open.attemptId}
          name={open.studentName ?? t("unnamed")}
          timeZone={timeZone}
          onClose={() => setOpen(null)}
        />
      ) : null}
    </section>
  );
}

function TimelineDialog({
  schoolId,
  classId,
  quizId,
  attemptId,
  name,
  timeZone,
  onClose,
}: {
  schoolId: string;
  classId: string;
  quizId: string;
  attemptId: string;
  name: string;
  timeZone: string;
  onClose: () => void;
}) {
  const t = useTranslations("school.exams.live");
  const tc = useTranslations("common");
  const query = useTimeline(schoolId, classId, quizId, attemptId);
  const formatInstant = useFormatInstant(timeZone);
  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto">
        <div className="mb-1 flex items-start gap-3">
          <DialogIcon icon={ActivityIcon} />
          <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
            <DialogTitle>{name}</DialogTitle>
            <DialogDescription>{t("timelineHelp")}</DialogDescription>
          </DialogHeader>
        </div>
        {query.isPending ? (
          <LoadingRows rows={3} />
        ) : query.isError ? (
          <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
        ) : query.data.signals.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("timelineEmpty")}</p>
        ) : (
          <ol className="flex flex-col gap-1">
            {query.data.signals.map((signal, index) => (
              <li key={`${signal.occurredAt}-${index}`} className="flex flex-wrap justify-between gap-2 border-b py-1.5 text-sm last:border-0">
                <span className="font-medium">{t(`signalType.${signal.type}`)}</span>
                <span className="text-muted-foreground">{formatInstant(signal.occurredAt)}</span>
              </li>
            ))}
          </ol>
        )}
        <DialogFooter>
          <Button type="button" variant="outline" onClick={onClose}>
            {tc("close")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
