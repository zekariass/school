"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CalculatorIcon, MessageSquareTextIcon, PencilLineIcon, SendIcon, Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { formatScore } from "@/lib/grading/entry";
import { isOverridden, parseOverride, periodRows, periodState, type PeriodRow } from "@/lib/grading/period";
import { countingPlan } from "@/lib/grading/plan";
import {
  clearPeriodOverride,
  commentPeriodGrade,
  computePeriodGrades,
  gk,
  overridePeriodGrade,
  publishPeriodGrades,
  unpublishPeriodGrades,
} from "@/lib/grading/queries";
import type { OverrideReason, PeriodGrade, UnpublishReason } from "@/lib/grading/types";
import { MAX_COMMENT, OVERRIDE_REASONS } from "@/lib/grading/view";
import { UnpublishDialog } from "./unpublish-dialog";
import { useGradebook, usePeriodGrades, usePlans } from "./use-grading";
import { Notice } from "@/components/ui/notice";

type Dialog = { kind: "override" | "comment"; row: PeriodRow } | { kind: "publish" | "unpublish" } | null;

/**
 * The period grades of one subject in one period: the weighted result the API computes from the marks (a teacher cannot type
 * it), the teacher's override with a reason code, a comment, and publication. A line is read-only once published; taking the
 * period back is for managers. Every refusal (an assessment not yet published, a changed result) is shown as the API's own
 * sentence. The students are the gradebook's (the same subject and period).
 */
export function PeriodGradesView({ schoolId, classId, subjectId, periodId, canManage }: { schoolId: string; classId: string; subjectId: string; periodId: string; canManage: boolean }) {
  const t = useTranslations("school.grading.period");
  const queryClient = useQueryClient();
  const ready = !!subjectId && !!periodId;
  const book = useGradebook(schoolId, classId, subjectId, periodId, ready);
  const lines = usePeriodGrades(schoolId, classId, subjectId, periodId);
  const plans = usePlans(schoolId, classId, subjectId, periodId);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [error, setError] = useState<string | null>(null);

  const settle = async () => {
    setDialog(null);
    await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
  };
  const fail = (caught: unknown) => setError(errorMessage(caught, t("failed")));

  const compute = useMutation({ gcTime: 0, mutationFn: () => computePeriodGrades(schoolId, classId, subjectId, periodId), onSuccess: () => {
      toast.success(t("computed"));
      return settle();
    }, onError: (e) => { setDialog(null); fail(e); } });
  const publish = useMutation({ gcTime: 0, mutationFn: () => publishPeriodGrades(schoolId, classId, subjectId, periodId), onSuccess: () => {
      toast.success(t("published"));
      return settle();
    }, onError: fail });
  const unpublish = useMutation({
    gcTime: 0,
    mutationFn: (reason: UnpublishReason) => unpublishPeriodGrades(schoolId, classId, subjectId, periodId, reason),
    onSuccess: () => {
      toast.success(t("unpublished"));
      return settle();
    },
    onError: fail,
  });

  if (!ready) return <EmptyNotice icon={CalculatorIcon}>{t("choose")}</EmptyNotice>;
  if (book.isPending || lines.isPending) return <LoadingRows rows={4} />;
  if (book.isError || lines.isError) return <ErrorNotice message={errorMessage(book.error ?? lines.error, t("loadFailed"))} onRetry={() => void (book.isError ? book.refetch() : lines.refetch())} />;

  const rows = periodRows(book.data.students, lines.data);
  const state = periodState(lines.data);
  // A subject with an active plan is published through its marklist.
  const planned = !!countingPlan(plans.data);
  const open = (next: Dialog) => {
    setError(null);
    setDialog(next);
  };

  return (
    <div className="flex flex-col gap-4" data-testid="period-grades">
      <div className="flex flex-wrap items-center gap-2">
        <Button type="button" variant="outline" onClick={() => { setError(null); compute.mutate(); }} disabled={compute.isPending || state === "published"} data-testid="period-compute">
          <CalculatorIcon aria-hidden />
          {state === "none" ? t("compute") : t("recompute")}
        </Button>
        {planned ? null : (
          <Button type="button" onClick={() => open({ kind: "publish" })} disabled={state === "none" || state === "published"} data-testid="period-publish">
            <SendIcon aria-hidden />
            {t("publish")}
          </Button>
        )}
        {canManage && !planned && (state === "published" || state === "mixed") ? (
          <Button type="button" variant="outline" onClick={() => open({ kind: "unpublish" })} data-testid="period-unpublish">
            <Undo2Icon aria-hidden />
            {t("unpublish")}
          </Button>
        ) : null}
        <Badge variant={state === "published" ? "default" : "outline"} data-testid="period-state">
          {t(`state.${state}`)}
        </Badge>
      </div>
      <p className="text-sm text-muted-foreground">{t("help")}</p>
      {planned ? (
        <Notice tone="neutral" data-testid="period-planned" role="status">
          {t("planned")}
        </Notice>
      ) : null}
      {error && !dialog ? <ErrorNotice message={error} /> : null}

      {rows.length === 0 ? (
        <EmptyNotice>{t("noStudents")}</EmptyNotice>
      ) : (
        <div className="overflow-x-auto rounded-lg border">
          <table className="w-full border-collapse text-sm">
            <caption className="sr-only">{t("caption")}</caption>
            <thead>
              <tr className="border-b bg-muted/40 text-start">
                <th scope="col" className="p-2 text-start font-semibold">{t("columns.student")}</th>
                <th scope="col" className="p-2 text-start font-semibold">{t("columns.computed")}</th>
                <th scope="col" className="p-2 text-start font-semibold">{t("columns.override")}</th>
                <th scope="col" className="p-2 text-start font-semibold">{t("columns.counts")}</th>
                <th scope="col" className="p-2 text-start font-semibold">{t("columns.status")}</th>
                <th scope="col" className="p-2 text-start font-semibold">{t("columns.actions")}</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <PeriodLine key={row.student.studentId} row={row} onOverride={() => open({ kind: "override", row })} onComment={() => open({ kind: "comment", row })} />
              ))}
            </tbody>
          </table>
        </div>
      )}

      {dialog?.kind === "override" && dialog.row.grade ? (
        <OverrideDialog schoolId={schoolId} classId={classId} name={dialog.row.student.displayName} grade={dialog.row.grade} onDone={settle} onClose={() => setDialog(null)} />
      ) : null}
      {dialog?.kind === "comment" && dialog.row.grade ? (
        <CommentDialog schoolId={schoolId} classId={classId} name={dialog.row.student.displayName} grade={dialog.row.grade} onDone={settle} onClose={() => setDialog(null)} />
      ) : null}
      {dialog?.kind === "publish" ? (
        <ConfirmDialog
          title={t("confirmPublish.title")}
          description={t("confirmPublish.body")}
          confirmLabel={t("confirmPublish.confirm")}
          destructive={false}
          pending={publish.isPending}
          error={error}
          onConfirm={() => { setError(null); publish.mutate(); }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog?.kind === "unpublish" ? (
        <UnpublishDialog
          title={t("confirmUnpublish.title")}
          description={t("confirmUnpublish.body")}
          pending={unpublish.isPending}
          error={error}
          onConfirm={(reason) => { setError(null); unpublish.mutate(reason); }}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}

function PeriodLine({ row, onOverride, onComment }: { row: PeriodRow; onOverride: () => void; onComment: () => void }) {
  const t = useTranslations("school.grading.period");
  const tr = useTranslations("school.grading.period.reasons");
  const { grade, student } = row;
  // FINAL lines belong to a submitted marklist and change only once it is sent back.
  const editable = !!grade && grade.status === "DRAFT";
  return (
    <tr className="border-b last:border-0" data-testid="period-line">
      <th scope="row" className="p-2 text-start font-medium">{student.displayName}</th>
      <td className="p-2 tabular-nums">{grade?.computedScore === undefined || grade?.computedScore === null ? "–" : formatScore(grade.computedScore)}</td>
      <td className="p-2">
        {grade && isOverridden(grade) ? (
          <span className="flex flex-col">
            <span className="tabular-nums">{formatScore(grade.finalScore!)}</span>
            {grade.overrideReasonCode ? <span className="text-xs text-muted-foreground">{tr(grade.overrideReasonCode)}</span> : null}
          </span>
        ) : (
          "–"
        )}
      </td>
      <td className="p-2">
        <span className="font-semibold tabular-nums">{grade?.score === undefined || grade?.score === null ? "–" : formatScore(grade.score)}</span>
        {grade?.gradeLabel ? <Badge variant="secondary" className="ms-2">{grade.gradeLabel}</Badge> : null}
      </td>
      <td className="p-2">{grade ? <Badge variant={grade.status === "PUBLISHED" ? "success" : "outline"}>{t(`lineStatus.${grade.status}`)}</Badge> : <span className="text-muted-foreground">{t("lineStatus.NONE")}</span>}</td>
      <td className="p-2">
        {editable ? (
          <span className="flex flex-wrap gap-1">
            <Button type="button" variant="outline" size="sm" onClick={onOverride} data-testid="period-override">
              <PencilLineIcon aria-hidden />
              {t("override.open")}
            </Button>
            <Button type="button" variant="ghost" size="sm" onClick={onComment} aria-label={t("comment.openFor", { name: student.displayName })}>
              <MessageSquareTextIcon aria-hidden />
              {t("comment.open")}
            </Button>
          </span>
        ) : null}
      </td>
    </tr>
  );
}

function OverrideDialog({ schoolId, classId, name, grade, onDone, onClose }: { schoolId: string; classId: string; name: string; grade: PeriodGrade; onDone: () => Promise<void>; onClose: () => void }) {
  const t = useTranslations("school.grading.period.override");
  const tr = useTranslations("school.grading.period.reasons");
  const [score, setScore] = useState(grade.finalScore === undefined || grade.finalScore === null ? "" : formatScore(grade.finalScore));
  const [reason, setReason] = useState<OverrideReason>(grade.overrideReasonCode ?? "CORRECTION");
  const [error, setError] = useState<string | null>(null);
  const [tried, setTried] = useState(false);
  const value = parseOverride(score);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => overridePeriodGrade(schoolId, classId, grade.id, { finalScore: value!, reasonCode: reason, expectedVersion: grade.version }),
    onSuccess: () => {
      toast.success(t("saved"));
      return onDone();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });
  const clear = useMutation({
    gcTime: 0,
    mutationFn: () => clearPeriodOverride(schoolId, classId, grade.id),
    onSuccess: () => {
      toast.success(t("cleared"));
      return onDone();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  return (
    <FormDialog
      title={t("title", { name })}
      description={t("help")}
      icon={PencilLineIcon}
      submitLabel={t("save")}
      pending={save.isPending || clear.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        setTried(true);
        if (value !== null) save.mutate();
      }}
      onClose={onClose}
    >
      <div className="flex flex-col gap-4" data-testid="period-override-dialog">
        <p className="text-sm text-muted-foreground">{t("computed", { score: grade.computedScore === undefined || grade.computedScore === null ? "–" : formatScore(grade.computedScore) })}</p>
        <FormField label={t("score")} hint={t("scoreHint")} error={tried && value === null ? t("scoreInvalid") : null}>
          {(props) => <Input {...props} inputMode="decimal" value={score} onChange={(e) => setScore(e.target.value)} data-testid="override-score" />}
        </FormField>
        <SelectField label={t("reason")} value={reason} onChange={(v) => setReason(v as OverrideReason)} options={OVERRIDE_REASONS.map((r) => ({ value: r, label: tr(r) }))} />
        {isOverridden(grade) ? (
          <Button type="button" variant="outline" className="self-start" onClick={() => { setError(null); clear.mutate(); }} disabled={clear.isPending} data-testid="override-clear">
            {t("clear")}
          </Button>
        ) : null}
      </div>
    </FormDialog>
  );
}

function CommentDialog({ schoolId, classId, name, grade, onDone, onClose }: { schoolId: string; classId: string; name: string; grade: PeriodGrade; onDone: () => Promise<void>; onClose: () => void }) {
  const t = useTranslations("school.grading.period.comment");
  const [text, setText] = useState(grade.teacherComment ?? "");
  const [error, setError] = useState<string | null>(null);
  const tooLong = text.length > MAX_COMMENT;
  const save = useMutation({
    gcTime: 0,
    mutationFn: () => commentPeriodGrade(schoolId, classId, grade.id, text.trim()),
    onSuccess: () => {
      toast.success(t("saved"));
      return onDone();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });
  return (
    <FormDialog
      title={t("title", { name })}
      description={t("help")}
      icon={MessageSquareTextIcon}
      submitLabel={t("save")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (!tooLong) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("label")} error={tooLong ? t("tooLong", { max: MAX_COMMENT }) : null}>
        {(props) => <Textarea {...props} rows={4} value={text} onChange={(e) => setText(e.target.value)} data-testid="period-comment" />}
      </FormField>
    </FormDialog>
  );
}
