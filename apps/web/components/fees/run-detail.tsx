"use client";

import { useQuery } from "@tanstack/react-query";
import { AlertTriangleIcon, ArrowLeftIcon, CheckIcon, PlayIcon, ReceiptTextIcon, UsersIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { useSaverInterval } from "@/components/data-saver";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage } from "@/lib/console/errors";
import { canManageFees } from "@/lib/fees/access";
import { FEES_GC_MS, fetchRun, fetchRunExceptions, fk, type RunException } from "@/lib/fees/queries";
import { runCanBillForReal, runCanDecide, runIsActive, summarizeRun } from "@/lib/fees/view";
import { ListBody, useFeeList, useProblemMessage } from "./fees-ui";
import { useStructureOptions } from "./lookups";
import { RunDialog, RunStageBadge } from "./runs-view";

/** One invoice run: its counts, who approved it, the students it could not bill, and what may be done next. */
export function RunDetail({ runId }: { runId: string }) {
  const t = useTranslations("school.fees.runs");
  const { school, permissions } = useSchool();
  const manage = canManageFees(permissions);
  const format = useFormatDate();
  const formatInstant = useFormatInstant(school.timezone);
  const structures = useStructureOptions();
  const [dialog, setDialog] = useState<"approve" | "cancel" | "real" | null>(null);
  const poll = useSaverInterval(5_000);
  const run = useQuery({
    queryKey: fk.run(school.id, runId),
    queryFn: () => fetchRun(school.id, runId),
    gcTime: FEES_GC_MS,
    refetchInterval: (query) => (query.state.data && runIsActive(query.state.data) && !query.state.data.awaitingApproval ? poll : false),
  });
  const base = `/s/${school.slug}/fees`;

  if (run.isPending) return <LoadingRows rows={5} />;
  if (run.isError) return <ErrorNotice message={errorMessage(run.error, t("loadFailed"))} onRetry={() => void run.refetch()} />;
  const data = run.data;
  const summary = summarizeRun(data);
  const structure = structures.data?.items.find((s) => s.id === data.feeStructureId)?.name ?? "";

  return (
    <div className="flex flex-col gap-6">
      <Link href={`${base}/runs`} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-primary underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-2xl font-bold">{data.dryRun ? t("detail.previewTitle") : t("detail.title")}</h2>
          <p className="text-muted-foreground">
            {structure}
            {structure ? " · " : ""}
            {t(`cycles.${data.billingCycle}`)}
            {" · "}
            {format(data.issueDate)}
          </p>
        </div>
        <RunStageBadge run={data} />
      </div>

      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <StatTile icon={UsersIcon} tone="grape" value={summary.considered} label={t("detail.considered")} testId="run-considered" />
        <StatTile icon={ReceiptTextIcon} tone="meadow" value={summary.created} label={data.dryRun ? t("detail.wouldCreate") : t("detail.created")} testId="run-created" />
        <StatTile icon={CheckIcon} tone="sky" value={summary.skipped} label={t("detail.skipped")} testId="run-skipped" />
        <StatTile icon={AlertTriangleIcon} tone="sunshine" value={summary.exceptions} label={t("detail.exceptions")} testId="run-exceptions" />
      </div>

      <dl className="grid gap-x-6 gap-y-2 text-sm sm:grid-cols-3">
        <div>
          <dt className="text-muted-foreground">{t("detail.kind")}</dt>
          <dd className="font-semibold">{data.dryRun ? t("kind.DRY") : t(`kind.${data.trigger}`)}</dd>
        </div>
        {data.startedAt ? (
          <div>
            <dt className="text-muted-foreground">{t("detail.started")}</dt>
            <dd className="font-semibold">{formatInstant(data.startedAt)}</dd>
          </div>
        ) : null}
        {data.finishedAt ? (
          <div>
            <dt className="text-muted-foreground">{t("detail.finished")}</dt>
            <dd className="font-semibold">{formatInstant(data.finishedAt)}</dd>
          </div>
        ) : null}
        {data.approvalMode && data.approvalMode !== "SECOND_PERSON" ? (
          <div className="sm:col-span-3">
            <dt className="sr-only">{t("detail.approval")}</dt>
            <dd className="text-muted-foreground">{t("detail.approvedByOne")}</dd>
          </div>
        ) : null}
      </dl>

      {data.awaitingApproval ? <p className="rounded-2xl bg-accent p-4 text-accent-foreground">{t("detail.awaiting")}</p> : null}
      {data.dryRun && data.status === "DONE" ? <p className="text-muted-foreground">{t("detail.previewNote")}</p> : null}

      {manage ? (
        <div className="flex flex-wrap gap-2">
          {runCanDecide(data) ? (
            <>
              <Button onClick={() => setDialog("approve")}>
                <CheckIcon className="size-4" aria-hidden />
                {t("approve")}
              </Button>
              <Button variant="outline" onClick={() => setDialog("cancel")}>
                <XIcon className="size-4" aria-hidden />
                {t("cancel")}
              </Button>
            </>
          ) : null}
          {runCanBillForReal(data) ? (
            <Button onClick={() => setDialog("real")}>
              <PlayIcon className="size-4" aria-hidden />
              {t("billForReal")}
            </Button>
          ) : null}
        </div>
      ) : null}
      {!data.dryRun && data.status === "DONE" ? (
        <p>
          <Link href={`${base}?runId=${data.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
            {t("detail.seeInvoices")}
          </Link>
        </p>
      ) : null}

      {summary.exceptions > 0 ? <Exceptions runId={runId} /> : null}

      {dialog === "approve" || dialog === "cancel" ? <DecideDialog runId={runId} action={dialog} onClose={() => setDialog(null)} /> : null}
      {dialog === "real" ? <RunDialog dryRun={data} onClose={() => setDialog(null)} /> : null}
    </div>
  );
}

function DecideDialog({ runId, action, onClose }: { runId: string; action: "approve" | "cancel"; onClose: () => void }) {
  const t = useTranslations("school.fees.runs");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const decide = useSubmit({
    mutationFn: async () =>
      unwrap(
        action === "approve"
          ? await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/runs/{runId}/approve", { params: { path: { schoolId: school.id, runId } } })
          : await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/runs/{runId}/cancel", { params: { path: { schoolId: school.id, runId } } }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t(`${action}Done`),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      title={t(`${action}Title`)}
      description={t(`${action}Body`)}
      confirmLabel={t(action)}
      destructive={action === "cancel"}
      pending={decide.isPending}
      error={decide.isError ? problem(decide.error, t("saveFailed")) : null}
      onConfirm={() => decide.mutate()}
      onClose={onClose}
    />
  );
}

/** The students a run could not bill. Listed here only: never in a notice. */
function Exceptions({ runId }: { runId: string }) {
  const te = useTranslations("school.fees.runs.exceptions");
  const { school } = useSchool();
  const list = useFeeList(fk.runExceptions(school.id, runId), (cursor) => fetchRunExceptions(school.id, runId, cursor));
  return (
    <section aria-labelledby="run-exceptions" className="flex flex-col gap-2">
      <h2 id="run-exceptions" className="text-lg font-bold">
        {te("title")}
      </h2>
      <p className="text-sm text-muted-foreground">{te("intro")}</p>
      <ListBody list={list} loadFailed={te("loadFailed")} empty={te("empty")} emptyIcon={AlertTriangleIcon}>
        {(rows: RunException[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{te("student")}</TableHead>
                  <TableHead>{te("reason")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((row) => (
                  <TableRow key={row.studentId}>
                    <TableCell className="font-semibold whitespace-normal">
                      <Link href={`/s/${school.slug}/fees/students/${row.studentId}`} className="inline-flex min-h-11 items-center underline-offset-4 hover:underline">
                        {row.studentName}
                      </Link>
                    </TableCell>
                    <TableCell className="whitespace-normal">{row.reasonCode === "NO_ASSIGNMENT" ? te("reasons.NO_ASSIGNMENT") : te("reasons.OTHER")}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
    </section>
  );
}
