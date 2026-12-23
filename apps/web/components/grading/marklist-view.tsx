"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { BarChart3Icon, CheckIcon, DownloadIcon, FileSpreadsheetIcon, PlusIcon, SendIcon, Undo2Icon, UploadIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { formatScore } from "@/lib/grading/entry";
import { REOPEN_REASONS, sheetLines } from "@/lib/grading/marklist";
import { countingPlan } from "@/lib/grading/plan";
import { downloadMarklistCsv, gk, openMarklist, reopenMarklist, stepMarklist, unpublishMarklist, type MarklistStep } from "@/lib/grading/queries";
import type { Assessment, Marklist, MarklistSheet, ReopenReason, UnpublishReason } from "@/lib/grading/types";
import { saveBlob } from "@/lib/points/queries";
import { Amendments } from "./amendments";
import { ReasonDialog } from "./reason-dialog";
import { UnpublishDialog } from "./unpublish-dialog";
import { useMarklists, useMarklistSheet, usePlans, useStatistics } from "./use-grading";
import { Notice } from "@/components/ui/notice";

/**
 * The marklist of one subject in one period: where it stands, the steps the API says the caller may take (`can`), the sheet the
 * API worked out (component marks, period score, label) and, once published, the amendments. Nothing here computes a mark.
 */
export function MarklistView({
  schoolId,
  classId,
  subjectId,
  periodId,
  assessments,
  canOpen,
  onShowPlan,
}: {
  schoolId: string;
  classId: string;
  subjectId: string;
  periodId: string;
  assessments: readonly Assessment[];
  /** Offers the "open" button to those who grade (the API decides again). */
  canOpen: boolean;
  onShowPlan: () => void;
}) {
  const t = useTranslations("school.grading.marklist");
  const queryClient = useQueryClient();
  const marklists = useMarklists(schoolId, classId, subjectId, periodId);
  const plans = usePlans(schoolId, classId, subjectId, periodId);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<string | null>(null);
  const open = useMutation({
    gcTime: 0,
    mutationFn: () => {
      key.current ??= newIdempotencyKey();
      return openMarklist(schoolId, classId, subjectId, periodId, key.current);
    },
    onSuccess: async () => {
      key.current = null;
      toast.success(t("opened"));
      await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  if (!subjectId || !periodId) return <EmptyNotice icon={FileSpreadsheetIcon}>{t("choose")}</EmptyNotice>;
  if (marklists.isPending || plans.isPending) return <LoadingRows rows={3} />;
  if (marklists.isError || plans.isError)
    return <ErrorNotice message={errorMessage(marklists.error ?? plans.error, t("loadFailed"))} onRetry={() => void (marklists.isError ? marklists.refetch() : plans.refetch())} />;
  const marklist = marklists.data[0];

  if (!marklist) {
    if (!countingPlan(plans.data)) {
      return (
        <EmptyNotice
          icon={FileSpreadsheetIcon}
          action={
            <Button type="button" variant="outline" onClick={onShowPlan} data-testid="marklist-to-plan">
              {t("toPlan")}
            </Button>
          }
        >
          {t("needsPlan")}
        </EmptyNotice>
      );
    }
    return (
      <div className="flex flex-col gap-3">
        <EmptyNotice
          icon={FileSpreadsheetIcon}
          action={
            canOpen ? (
              <Button
                type="button"
                onClick={() => {
                  setError(null);
                  open.mutate();
                }}
                disabled={open.isPending}
                data-testid="marklist-open"
              >
                <PlusIcon aria-hidden />
                {t("open")}
              </Button>
            ) : undefined
          }
        >
          {t("notOpened")}
        </EmptyNotice>
        {error ? <ErrorNotice message={error} /> : null}
      </div>
    );
  }
  return <OpenMarklist key={marklist.id} schoolId={schoolId} classId={classId} marklist={marklist} assessments={assessments} />;
}

type Dialog = MarklistStep | "reopen" | "unpublish" | null;

function OpenMarklist({ schoolId, classId, marklist, assessments }: { schoolId: string; classId: string; marklist: Marklist; assessments: readonly Assessment[] }) {
  const t = useTranslations("school.grading.marklist");
  const tr = useTranslations("school.grading.marklist.reopenReasons");
  const format = useFormatInstant();
  const queryClient = useQueryClient();
  const sheet = useMarklistSheet(schoolId, classId, marklist.id);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [error, setError] = useState<string | null>(null);
  const [statistics, setStatistics] = useState(false);

  const settle = async () => {
    setDialog(null);
    await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
  };
  const fail = (e: unknown) => setError(errorMessage(e, t("failed")));
  const step = useMutation({
    gcTime: 0,
    mutationFn: (next: MarklistStep) => stepMarklist(schoolId, classId, marklist.id, next),
    onSuccess: (_, next) => {
      toast.success(t(`done.${next}`));
      return settle();
    },
    onError: fail,
  });
  const reopen = useMutation({
    gcTime: 0,
    mutationFn: (reason: ReopenReason) => reopenMarklist(schoolId, classId, marklist.id, reason),
    onSuccess: () => {
      toast.success(t("done.reopen"));
      return settle();
    },
    onError: fail,
  });
  const unpublish = useMutation({
    gcTime: 0,
    mutationFn: (reason: UnpublishReason) => unpublishMarklist(schoolId, classId, marklist.id, reason),
    onSuccess: () => {
      toast.success(t("done.unpublish"));
      return settle();
    },
    onError: fail,
  });
  const exportCsv = useMutation({
    gcTime: 0,
    mutationFn: () => downloadMarklistCsv(schoolId, classId, marklist.id),
    // The file name is fixed: a name of a class or a child never goes into it.
    onSuccess: (blob) => saveBlob(blob, "marklist.csv"),
    onError: fail,
  });

  const ask = (next: Dialog) => {
    setError(null);
    setDialog(next);
  };
  const { can, status } = marklist;

  return (
    <div className="flex flex-col gap-4" data-testid="marklist">
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant={status === "PUBLISHED" ? "default" : status === "DRAFT" || status === "REOPENED" ? "outline" : "secondary"} data-testid="marklist-status">
          {t(`status.${status}`)}
        </Badge>
        {status === "PUBLISHED" && marklist.publishedAt ? <span className="text-sm text-muted-foreground">{t("publishedAt", { when: format(marklist.publishedAt) })}</span> : null}
        {status === "APPROVED" && marklist.approvedAt ? <span className="text-sm text-muted-foreground">{t("approvedAt", { when: format(marklist.approvedAt) })}</span> : null}
        {status === "SUBMITTED" && marklist.submittedAt ? <span className="text-sm text-muted-foreground">{t("submittedAt", { when: format(marklist.submittedAt) })}</span> : null}
        <span className="ms-auto flex flex-wrap gap-2">
          {can.submit ? (
            <Button type="button" onClick={() => ask("submit")} data-testid="marklist-submit">
              <UploadIcon aria-hidden />
              {t("submit")}
            </Button>
          ) : null}
          {can.approve ? (
            <Button type="button" onClick={() => ask("approve")} data-testid="marklist-approve">
              <CheckIcon aria-hidden />
              {t("approve")}
            </Button>
          ) : null}
          {can.publish ? (
            <Button type="button" onClick={() => ask("publish")} data-testid="marklist-publish">
              <SendIcon aria-hidden />
              {t("publish")}
            </Button>
          ) : null}
          {can.reopen ? (
            <Button type="button" variant="outline" onClick={() => ask("reopen")} data-testid="marklist-reopen">
              <Undo2Icon aria-hidden />
              {t("reopen")}
            </Button>
          ) : null}
          {can.unpublish ? (
            <Button type="button" variant="outline" onClick={() => ask("unpublish")} data-testid="marklist-unpublish">
              <Undo2Icon aria-hidden />
              {t("unpublish")}
            </Button>
          ) : null}
        </span>
      </div>
      <p className="text-sm text-muted-foreground">{t(`help.${status}`)}</p>
      {marklist.approvalRequired && status !== "PUBLISHED" ? <Notice tone="neutral" role="status">{t("approvalRequired")}</Notice> : null}
      {status === "REOPENED" && marklist.reopenReasonCode ? <Notice tone="neutral" role="status">{t("reopenedBecause", { reason: tr(marklist.reopenReasonCode) })}</Notice> : null}

      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" aria-expanded={statistics} onClick={() => setStatistics((v) => !v)} data-testid="marklist-statistics-toggle">
          <BarChart3Icon aria-hidden />
          {t(statistics ? "statistics.hide" : "statistics.show")}
        </Button>
        <Button
          type="button"
          variant="outline"
          onClick={() => {
            setError(null);
            exportCsv.mutate();
          }}
          disabled={exportCsv.isPending}
          data-testid="marklist-export"
        >
          <DownloadIcon aria-hidden />
          {t("export")}
        </Button>
      </div>
      {error && !dialog ? <ErrorNotice message={error} /> : null}
      {statistics ? <Statistics schoolId={schoolId} classId={classId} marklistId={marklist.id} /> : null}

      {sheet.isPending ? (
        <LoadingRows rows={4} />
      ) : sheet.isError ? (
        <ErrorNotice message={errorMessage(sheet.error, t("loadFailed"))} onRetry={() => void sheet.refetch()} />
      ) : (
        <>
          <Sheet sheet={sheet.data} />
          <Amendments schoolId={schoolId} classId={classId} sheet={sheet.data} assessments={assessments} />
        </>
      )}

      {dialog === "submit" || dialog === "approve" || dialog === "publish" ? (
        <ConfirmDialog
          title={t(`confirm.${dialog}.title`)}
          description={t(`confirm.${dialog}.body`)}
          confirmLabel={t(dialog)}
          destructive={false}
          pending={step.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            step.mutate(dialog);
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "reopen" ? (
        <ReasonDialog<ReopenReason>
          title={t("confirm.reopen.title")}
          description={t("confirm.reopen.body")}
          icon={Undo2Icon}
          submitLabel={t("reopen")}
          options={REOPEN_REASONS.map((value) => ({ value, label: tr(value) }))}
          pending={reopen.isPending}
          error={error}
          onConfirm={(reason) => {
            setError(null);
            reopen.mutate(reason);
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "unpublish" ? (
        <UnpublishDialog
          title={t("confirm.unpublish.title")}
          description={t("confirm.unpublish.body")}
          pending={unpublish.isPending}
          error={error}
          onConfirm={(reason) => {
            setError(null);
            unpublish.mutate(reason);
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}

const show = (value: number | undefined) => (value === undefined || value === null ? "–" : formatScore(value));

/** The sheet exactly as the API worked it out: one row per student, in the API's order. */
function Sheet({ sheet }: { sheet: MarklistSheet }) {
  const t = useTranslations("school.grading.marklist.sheet");
  const tl = useTranslations("school.grading.period.lineStatus");
  const { components } = sheet.plan;
  const lines = sheetLines(sheet.students, sheet.rows);
  if (lines.length === 0) return <EmptyNotice>{t("noStudents")}</EmptyNotice>;
  return (
    <div className="overflow-x-auto rounded-lg border" data-testid="marklist-sheet">
      <table className="w-full border-collapse text-sm">
        <caption className="sr-only">{t("caption")}</caption>
        <thead>
          <tr className="border-b bg-muted/40">
            <th scope="col" className="sticky start-0 z-10 min-w-40 bg-muted p-2 text-start font-semibold">
              {t("student")}
            </th>
            {components.map((c) => (
              <th key={c.id} scope="col" className="min-w-28 p-2 text-start align-bottom font-semibold">
                {c.name}
                <span className="block text-xs font-normal text-muted-foreground">{t("componentHead", { weight: formatScore(c.weightPct), max: formatScore(c.maxScore) })}</span>
              </th>
            ))}
            <th scope="col" className="p-2 text-start font-semibold">
              {t("computed")}
            </th>
            <th scope="col" className="p-2 text-start font-semibold">
              {t("override")}
            </th>
            <th scope="col" className="p-2 text-start font-semibold">
              {t("score")}
            </th>
            <th scope="col" className="p-2 text-start font-semibold">
              {t("state")}
            </th>
          </tr>
        </thead>
        <tbody>
          {lines.map(({ student, row }) => (
            <tr key={student.studentId} className="border-b last:border-0" data-testid="marklist-row">
              <th scope="row" className="sticky start-0 z-10 bg-card p-2 text-start font-medium">
                {student.displayName}
              </th>
              {components.map((c) => {
                const part = row?.components.find((p) => p.componentId === c.id);
                return (
                  <td key={c.id} className="p-2 tabular-nums">
                    {part?.marks === undefined || part.marks === null ? "–" : t("marks", { marks: formatScore(part.marks) })}
                    {part?.percent === undefined || part.percent === null ? null : <span className="block text-xs text-muted-foreground">{t("percent", { percent: formatScore(part.percent) })}</span>}
                  </td>
                );
              })}
              <td className="p-2 tabular-nums">{show(row?.computedScore)}</td>
              <td className="p-2 tabular-nums">{show(row?.finalScore)}</td>
              <td className="p-2">
                <span className="font-semibold tabular-nums">{show(row?.score)}</span>
                {row?.gradeLabel ? (
                  <Badge variant="secondary" className="ms-2">
                    {row.gradeLabel}
                  </Badge>
                ) : null}
              </td>
              <td className="p-2">{row?.periodGradeStatus ? <Badge variant="outline">{tl(row.periodGradeStatus)}</Badge> : <span className="text-muted-foreground">{tl("NONE")}</span>}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** Numbers only (no name, no student): what the API says about the subject's period scores. */
function Statistics({ schoolId, classId, marklistId }: { schoolId: string; classId: string; marklistId: string }) {
  const t = useTranslations("school.grading.marklist.statistics");
  const query = useStatistics(schoolId, classId, marklistId);
  if (query.isPending) return <LoadingRows rows={2} />;
  if (query.isError) return <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />;
  const s = query.data;
  const facts: [string, string][] = [
    [t("students"), String(s.students)],
    [t("mean"), show(s.mean)],
    [t("median"), show(s.median)],
    [t("lowest"), show(s.lowest)],
    [t("highest"), show(s.highest)],
    [t("passRate", { percent: s.passPercent }), s.passRate === undefined || s.passRate === null ? "–" : t("percent", { percent: formatScore(s.passRate) })],
  ];
  return (
    <section aria-label={t("title")} className="flex flex-col gap-3 rounded-lg border p-4" data-testid="marklist-statistics">
      <dl className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-3">
        {facts.map(([label, value]) => (
          <div key={label} className="flex flex-col">
            <dt className="text-muted-foreground">{label}</dt>
            <dd className="font-semibold tabular-nums">{value}</dd>
          </div>
        ))}
      </dl>
      <table className="w-full max-w-sm border-collapse text-sm">
        <caption className="pb-1 text-start font-semibold">{t("distribution")}</caption>
        <thead>
          <tr className="border-b">
            <th scope="col" className="p-1 text-start font-medium">
              {t("range")}
            </th>
            <th scope="col" className="p-1 text-start font-medium">
              {t("students")}
            </th>
          </tr>
        </thead>
        <tbody>
          {s.distribution.map((bucket) => (
            <tr key={bucket.from} className="border-b tabular-nums last:border-0">
              <th scope="row" className="p-1 text-start font-normal">
                {t("bucket", { from: bucket.from, to: bucket.to })}
              </th>
              <td className="p-1">{bucket.students}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
