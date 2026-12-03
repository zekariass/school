"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CalculatorIcon, DownloadIcon, MessageSquareTextIcon, SendIcon, TrophyIcon, Undo2Icon } from "lucide-react";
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
import { homeroomBody, homeroomFrom, MAX_CONDUCT, MAX_HOMEROOM, PROMOTION_DECISIONS, type HomeroomFormState } from "@/lib/grading/marklist";
import { computePeriodResults, downloadPeriodResultsCsv, gk, publishPeriodResults, unpublishPeriodResults, updatePeriodResult } from "@/lib/grading/queries";
import type { PeriodResult, PromotionDecision, UnpublishReason } from "@/lib/grading/types";
import { saveBlob } from "@/lib/points/queries";
import { UnpublishDialog } from "./unpublish-dialog";
import { useClassPeriodResults } from "./use-grading";

type Dialog = "publish" | "unpublish" | { result: PeriodResult } | null;

const show = (value: number | undefined) => (value === undefined || value === null ? "–" : formatScore(value));
const sent = (value: number | undefined): value is number => value !== undefined && value !== null;

/**
 * The results of the class across its subjects in one period, exactly as the API sends them: in the API's order (by name, never
 * by rank), with a rank only where the school's setting lets staff see one and the API sent it. Working out, the homeroom's
 * words and publication follow `canManage`; taking results back follows the person's `canManage` of grading.
 */
export function ClassResultsView({ schoolId, classId, periodId, canTakeBack }: { schoolId: string; classId: string; periodId: string; canTakeBack: boolean }) {
  const t = useTranslations("school.grading.results");
  const tl = useTranslations("school.grading.period.lineStatus");
  const tp = useTranslations("school.grading.results.promotions");
  const queryClient = useQueryClient();
  const query = useClassPeriodResults(schoolId, classId, periodId);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [error, setError] = useState<string | null>(null);

  const settle = async () => {
    setDialog(null);
    await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
  };
  const fail = (e: unknown) => setError(errorMessage(e, t("failed")));
  const compute = useMutation({
    gcTime: 0,
    mutationFn: () => computePeriodResults(schoolId, classId, periodId),
    onSuccess: () => {
      toast.success(t("computed"));
      return settle();
    },
    onError: fail,
  });
  const publish = useMutation({
    gcTime: 0,
    mutationFn: () => publishPeriodResults(schoolId, classId, periodId),
    onSuccess: () => {
      toast.success(t("published"));
      return settle();
    },
    onError: fail,
  });
  const unpublish = useMutation({
    gcTime: 0,
    mutationFn: (reason: UnpublishReason) => unpublishPeriodResults(schoolId, classId, periodId, reason),
    onSuccess: () => {
      toast.success(t("unpublished"));
      return settle();
    },
    onError: fail,
  });
  const exportCsv = useMutation({
    gcTime: 0,
    mutationFn: () => downloadPeriodResultsCsv(schoolId, classId, periodId),
    // The file name is fixed: a name of a class or a child never goes into it.
    onSuccess: (blob) => saveBlob(blob, "class-results.csv"),
    onError: fail,
  });

  if (!periodId) return <EmptyNotice icon={TrophyIcon}>{t("choose")}</EmptyNotice>;
  if (query.isPending) return <LoadingRows rows={4} />;
  if (query.isError) return <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />;
  const sheet = query.data;
  const published = sheet.results.some((r) => r.status === "PUBLISHED");
  const ranks = sheet.rankVisibility !== "NONE";
  const gradeRanks = ranks && sheet.results.some((r) => sent(r.gradeRank));
  const ask = (next: Dialog) => {
    setError(null);
    setDialog(next);
  };
  const rankCell = (rank: number | undefined, size: number | undefined) => (!sent(rank) ? "–" : sent(size) ? t("rank", { rank, size }) : String(rank));

  return (
    <div className="flex flex-col gap-4" data-testid="class-results">
      <div className="flex flex-wrap items-center gap-2">
        {sheet.canManage ? (
          <>
            <Button
              type="button"
              variant="outline"
              onClick={() => {
                setError(null);
                compute.mutate();
              }}
              disabled={compute.isPending || published}
              data-testid="results-compute"
            >
              <CalculatorIcon aria-hidden />
              {t(sheet.results.length === 0 ? "compute" : "recompute")}
            </Button>
            <Button type="button" onClick={() => ask("publish")} disabled={sheet.results.length === 0} data-testid="results-publish">
              <SendIcon aria-hidden />
              {t("publish")}
            </Button>
          </>
        ) : null}
        {canTakeBack && published ? (
          <Button type="button" variant="outline" onClick={() => ask("unpublish")} data-testid="results-unpublish">
            <Undo2Icon aria-hidden />
            {t("unpublish")}
          </Button>
        ) : null}
        {sheet.results.length > 0 ? (
          <Button
            type="button"
            variant="outline"
            onClick={() => {
              setError(null);
              exportCsv.mutate();
            }}
            disabled={exportCsv.isPending}
            data-testid="results-export"
          >
            <DownloadIcon aria-hidden />
            {t("export")}
          </Button>
        ) : null}
      </div>
      <p className="text-sm text-muted-foreground">{t("help")}</p>
      <p className="text-sm text-muted-foreground" data-testid="results-rank-rule">
        {t(`rankRule.${sheet.rankVisibility}`)}
      </p>
      {error && !dialog ? <ErrorNotice message={error} /> : null}

      {sheet.results.length === 0 ? (
        <EmptyNotice icon={TrophyIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <div className="overflow-x-auto rounded-2xl border">
          <table className="w-full border-collapse text-sm">
            <caption className="sr-only">{t("caption")}</caption>
            <thead>
              <tr className="border-b bg-muted/40">
                <th scope="col" className="sticky start-0 z-10 min-w-40 bg-muted p-2 text-start font-semibold">
                  {t("columns.student")}
                </th>
                <th scope="col" className="p-2 text-start font-semibold">
                  {t("columns.total")}
                </th>
                <th scope="col" className="p-2 text-start font-semibold">
                  {t("columns.average")}
                </th>
                <th scope="col" className="p-2 text-start font-semibold">
                  {t("columns.subjects")}
                </th>
                {ranks ? (
                  <th scope="col" className="p-2 text-start font-semibold">
                    {t("columns.classRank")}
                  </th>
                ) : null}
                {gradeRanks ? (
                  <th scope="col" className="p-2 text-start font-semibold">
                    {t("columns.gradeRank")}
                  </th>
                ) : null}
                <th scope="col" className="p-2 text-start font-semibold">
                  {t("columns.conduct")}
                </th>
                {sheet.yearEnd ? (
                  <th scope="col" className="p-2 text-start font-semibold">
                    {t("columns.promotion")}
                  </th>
                ) : null}
                <th scope="col" className="p-2 text-start font-semibold">
                  {t("columns.status")}
                </th>
                {sheet.canManage ? (
                  <th scope="col" className="p-2 text-start font-semibold">
                    {t("columns.actions")}
                  </th>
                ) : null}
              </tr>
            </thead>
            <tbody>
              {sheet.results.map((r) => (
                <tr key={r.id} className="border-b last:border-0" data-testid="results-row">
                  <th scope="row" className="sticky start-0 z-10 bg-card p-2 text-start font-medium">
                    {r.displayName ?? t("unnamed")}
                  </th>
                  <td className="p-2 tabular-nums">{show(r.totalScore)}</td>
                  <td className="p-2">
                    <span className="font-semibold tabular-nums">{show(r.averageScore)}</span>
                    {r.gradeLabel ? (
                      <Badge variant="secondary" className="ms-2">
                        {r.gradeLabel}
                      </Badge>
                    ) : null}
                  </td>
                  <td className="p-2 tabular-nums">{r.subjectsCounted ?? "–"}</td>
                  {ranks ? (
                    <td className="p-2 tabular-nums" data-testid="results-class-rank">
                      {rankCell(r.classRank, r.classSize)}
                    </td>
                  ) : null}
                  {gradeRanks ? <td className="p-2 tabular-nums">{rankCell(r.gradeRank, r.gradeSize)}</td> : null}
                  <td className="p-2">
                    {r.conductLabel ?? "–"}
                    {r.homeroomComment ? <span className="block max-w-xs text-xs whitespace-pre-wrap text-muted-foreground">{r.homeroomComment}</span> : null}
                  </td>
                  {sheet.yearEnd ? <td className="p-2">{tp(r.promotionDecision)}</td> : null}
                  <td className="p-2">
                    <Badge variant={r.status === "PUBLISHED" ? "default" : "outline"}>{tl(r.status)}</Badge>
                  </td>
                  {sheet.canManage ? (
                    <td className="p-2">
                      {r.status !== "PUBLISHED" ? (
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          onClick={() => ask({ result: r })}
                          aria-label={t("homeroom.openFor", { name: r.displayName ?? t("unnamed") })}
                          data-testid="results-homeroom"
                        >
                          <MessageSquareTextIcon aria-hidden />
                          {t("homeroom.open")}
                        </Button>
                      ) : null}
                    </td>
                  ) : null}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {dialog === "publish" ? (
        <ConfirmDialog
          title={t("confirmPublish.title")}
          description={t("confirmPublish.body")}
          confirmLabel={t("publish")}
          destructive={false}
          pending={publish.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            publish.mutate();
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "unpublish" ? (
        <UnpublishDialog
          title={t("confirmUnpublish.title")}
          description={t("confirmUnpublish.body")}
          pending={unpublish.isPending}
          error={error}
          onConfirm={(reason) => {
            setError(null);
            unpublish.mutate(reason);
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog !== null && typeof dialog === "object" ? (
        <HomeroomDialog schoolId={schoolId} classId={classId} result={dialog.result} yearEnd={sheet.yearEnd} onDone={settle} onClose={() => setDialog(null)} />
      ) : null}
    </div>
  );
}

function HomeroomDialog({
  schoolId,
  classId,
  result,
  yearEnd,
  onDone,
  onClose,
}: {
  schoolId: string;
  classId: string;
  result: PeriodResult;
  yearEnd: boolean;
  onDone: () => Promise<void>;
  onClose: () => void;
}) {
  const t = useTranslations("school.grading.results.homeroom");
  const tp = useTranslations("school.grading.results.promotions");
  const [state, setState] = useState<HomeroomFormState>(() => homeroomFrom(result));
  const [error, setError] = useState<string | null>(null);
  const conductLong = state.conductLabel.trim().length > MAX_CONDUCT;
  const commentLong = state.homeroomComment.trim().length > MAX_HOMEROOM;
  const set = (patch: Partial<HomeroomFormState>) => setState((prev) => ({ ...prev, ...patch }));
  const save = useMutation({
    gcTime: 0,
    mutationFn: () => updatePeriodResult(schoolId, classId, result.id, homeroomBody(state, result, yearEnd)),
    onSuccess: () => {
      toast.success(t("saved"));
      return onDone();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });
  return (
    <FormDialog
      title={t("title", { name: result.displayName ?? "" })}
      description={t("help")}
      icon={MessageSquareTextIcon}
      submitLabel={t("save")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (!conductLong && !commentLong) save.mutate();
      }}
      onClose={onClose}
    >
      <div className="flex flex-col gap-4" data-testid="homeroom-form">
        <FormField label={t("conduct")} error={conductLong ? t("tooLong", { max: MAX_CONDUCT }) : null}>
          {(props) => <Input {...props} value={state.conductLabel} onChange={(e) => set({ conductLabel: e.target.value })} />}
        </FormField>
        <FormField label={t("comment")} error={commentLong ? t("tooLong", { max: MAX_HOMEROOM }) : null}>
          {(props) => <Textarea {...props} rows={4} value={state.homeroomComment} onChange={(e) => set({ homeroomComment: e.target.value })} />}
        </FormField>
        {yearEnd ? (
          <SelectField
            label={t("promotion")}
            value={state.promotionDecision}
            onChange={(v) => set({ promotionDecision: v as PromotionDecision })}
            options={PROMOTION_DECISIONS.map((value) => ({ value, label: tp(value) }))}
          />
        ) : null}
      </div>
    </FormDialog>
  );
}
