"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { DownloadIcon, FileDownIcon, Loader2Icon, PlayIcon, Trash2Icon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { useSaverInterval } from "@/components/data-saver";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { SelectField } from "@/components/school/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { cancelJob, fetchFileLink, fetchJobs, fetchTypes, removeJob, REPORTS_GC_MS, rk, startJob } from "@/lib/reports/queries";
import type { JobStatus, ReportJob, ReportScope, ReportType } from "@/lib/reports/types";
import { buildParameters, canDownload, daysLeft, formProblem, isActive, pollInterval, progressOf, typedParams } from "@/lib/reports/view";

/**
 * The Downloads panel (U-34): start a report that is prepared in the background, follow it, download it while it is kept, cancel or
 * remove it. Everything shown is what the API sent for the signed-in person's own jobs; what may be asked is the list the API gives
 * for this school (or the platform), never a rule of ours. The job rows hold codes, dates and counts only (no figure, no name), and
 * the file is opened through a short signed link that is used at once and never kept.
 */
export function DownloadsPanel({ scope }: { scope: ReportScope }) {
  const types = useQuery({ queryKey: rk.types(scope), queryFn: () => fetchTypes(scope), gcTime: REPORTS_GC_MS, staleTime: 60_000 });
  const t = useTranslations("reports");
  return (
    <div className="flex flex-col gap-6" data-testid="downloads-panel">
      <NewReport scope={scope} types={types.data} loading={types.isPending} error={types.isError ? types.error : null} />
      <Jobs scope={scope} />
      <p className="text-sm text-muted-foreground">{t("privacyNote")}</p>
    </div>
  );
}

/** The label of a report type: its own, else the code (a report added by a module before its words are). */
export function useTypeLabel(): (type: string) => string {
  const t = useTranslations("reports.types");
  return (type) => (t.has(type as never) ? t(type as never) : type);
}

function NewReport({ scope, types, loading, error }: { scope: ReportScope; types: ReportType[] | undefined; loading: boolean; error: unknown }) {
  const t = useTranslations("reports.new");
  const label = useTypeLabel();
  const [type, setType] = useState("");
  const [values, setValues] = useState<Record<string, string>>({});
  const paramT = useTranslations("reports.param");
  const paramLabel = (name: string) => (paramT.has(name as never) ? paramT(name as never) : name);
  const chosen = types?.find((x) => x.type === type);
  const problem = chosen ? formProblem(chosen, values) : null;

  const start = useSubmit({
    mutationFn: (_: void, key) => startJob(scope, type, chosen ? buildParameters(chosen, values) : {}, key),
    invalidate: [rk.jobs(scope)],
    successMessage: t("started"),
    errorFallback: t("failed"),
    gcTime: 0,
  });

  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-lg">{t("title")}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {loading ? <LoadingRows rows={1} /> : null}
        {error ? <ErrorNotice message={errorMessage(error, t("typesFailed"))} /> : null}
        {types && types.length === 0 ? <EmptyNotice icon={FileDownIcon}>{t("none")}</EmptyNotice> : null}
        {types && types.length > 0 ? (
          <form
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault();
              if (chosen && !problem) start.mutate();
            }}
          >
            <SelectField
              label={t("report")}
              value={type}
              onChange={(value) => {
                setType(value);
                setValues({});
              }}
              placeholder={t("choose")}
              options={types.map((x) => ({ value: x.type, label: label(x.type) }))}
              className="max-w-md"
            />
            {chosen ? (
              <div className="flex flex-wrap items-end gap-3">
                {typedParams(chosen).map((param) => (
                  <FormField key={param.name} label={paramLabel(param.name)} className="w-44">
                    {(props) => (
                      <Input
                        {...props}
                        type={param.kind === "DATE" ? "date" : "number"}
                        inputMode={param.kind === "YEAR" ? "numeric" : undefined}
                        className="h-11"
                        value={values[param.name] ?? ""}
                        onChange={(event) => setValues({ ...values, [param.name]: event.target.value })}
                      />
                    )}
                  </FormField>
                ))}
              </div>
            ) : null}
            {chosen ? <p className="text-sm text-muted-foreground">{t("defaultsHint")}</p> : null}
            {problem ? (
              <p role="alert" className="text-sm font-medium text-destructive">
                {problem === "range" ? t("range") : t("missing")}
              </p>
            ) : null}
            <div>
              <Button type="submit" className="min-h-11" disabled={!chosen || !!problem || start.isPending}>
                {start.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : <PlayIcon className="size-4" aria-hidden />}
                {start.isPending ? t("starting") : t("start")}
              </Button>
            </div>
          </form>
        ) : null}
      </CardContent>
    </Card>
  );
}

function Jobs({ scope }: { scope: ReportScope }) {
  const t = useTranslations("reports.jobs");
  const interval = useSaverInterval(3_000);
  const jobs = useQuery({
    queryKey: rk.jobs(scope),
    queryFn: () => fetchJobs(scope),
    gcTime: REPORTS_GC_MS,
    refetchInterval: (query) => (pollInterval(query.state.data?.items) === false ? false : interval),
  });
  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-lg">{t("title")}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {jobs.isPending ? <LoadingRows rows={2} /> : null}
        {jobs.isError ? <ErrorNotice message={errorMessage(jobs.error, t("failed"))} onRetry={() => void jobs.refetch()} /> : null}
        {jobs.data && jobs.data.items.length === 0 ? <EmptyNotice icon={FileDownIcon}>{t("empty")}</EmptyNotice> : null}
        {jobs.data?.items.map((job) => <JobRow key={job.id} scope={scope} job={job} now={jobs.dataUpdatedAt} />)}
      </CardContent>
    </Card>
  );
}

const STATUS_TONE: Record<JobStatus, "default" | "secondary" | "destructive" | "outline"> = {
  QUEUED: "secondary",
  RUNNING: "secondary",
  COMPLETED: "default",
  FAILED: "destructive",
  CANCELLED: "outline",
  EXPIRED: "outline",
};

/** `now` is when the list was last answered (a render never reads the clock). */
function JobRow({ scope, job, now }: { scope: ReportScope; job: ReportJob; now: number }) {
  const t = useTranslations("reports.jobs");
  const label = useTypeLabel();
  const format = useFormatInstant();
  const queryClient = useQueryClient();
  const refresh = () => queryClient.invalidateQueries({ queryKey: rk.jobs(scope) });
  const progress = progressOf(job);
  const days = daysLeft(job, now);

  const open = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      const url = await fetchFileLink(job.mediaId as string);
      const link = document.createElement("a");
      link.href = url;
      link.rel = "noopener noreferrer";
      link.hidden = true;
      document.body.append(link);
      link.click();
      link.remove();
    },
  });
  const cancel = useMutation({ gcTime: 0, mutationFn: () => cancelJob(job.id), onSuccess: refresh });
  const remove = useMutation({ gcTime: 0, mutationFn: () => removeJob(job.id), onSuccess: refresh });
  const failure = [open, cancel, remove].find((m) => m.isError);

  return (
    <div className="flex flex-col gap-2 rounded-2xl border bg-card p-4" data-testid="download-row">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2">
          <h3 className="font-semibold">{label(job.type)}</h3>
          <Badge variant={STATUS_TONE[job.status]}>{t(`status.${job.status}`)}</Badge>
          {job.cancelRequested ? <span className="text-sm text-muted-foreground">{t("cancelling")}</span> : null}
        </div>
        <span className="text-sm text-muted-foreground">{t("asked", { when: format(job.createdAt) })}</span>
      </div>

      {isActive(job) ? (
        <div className="flex flex-col gap-1" role="status">
          {progress !== null ? (
            <div className="h-2 overflow-hidden rounded-full bg-muted" aria-hidden>
              <div className="h-full rounded-full bg-primary" style={{ width: `${progress}%` }} />
            </div>
          ) : null}
          <p className="text-sm text-muted-foreground">
            {job.status === "QUEUED" ? t("waiting") : t("rows", { count: job.rowsWritten ?? 0 })}
            {progress !== null && job.status === "RUNNING" ? ` · ${progress}%` : ""}
          </p>
        </div>
      ) : null}

      {job.status === "COMPLETED" ? (
        <p className="text-sm text-muted-foreground">
          {t("rows", { count: job.rowsWritten ?? 0 })}
          {job.expiresAt ? ` · ${t("keptUntil", { when: format(job.expiresAt), days: days ?? 0 })}` : ""}
        </p>
      ) : null}
      {job.status === "FAILED" ? <p className="text-sm text-destructive">{job.failureMessage ?? t("failedGeneric")}</p> : null}
      {job.status === "EXPIRED" ? <p className="text-sm text-muted-foreground">{t("expired")}</p> : null}

      <div className="flex flex-wrap gap-2">
        {canDownload(job, now) ? (
          <Button className="min-h-11" disabled={open.isPending} onClick={() => open.mutate()}>
            {open.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : <DownloadIcon className="size-4" aria-hidden />}
            {t("download")}
          </Button>
        ) : null}
        {isActive(job) && !job.cancelRequested ? (
          <Button variant="outline" className="min-h-11" disabled={cancel.isPending} onClick={() => cancel.mutate()}>
            <XIcon className="size-4" aria-hidden />
            {t("cancel")}
          </Button>
        ) : null}
        {!isActive(job) ? (
          <Button variant="ghost" className="min-h-11" disabled={remove.isPending} onClick={() => remove.mutate()}>
            <Trash2Icon className="size-4" aria-hidden />
            {job.status === "COMPLETED" ? t("deleteFile") : t("remove")}
          </Button>
        ) : null}
      </div>
      {failure ? <ErrorNotice message={errorMessage(failure.error, t("actionFailed"))} /> : null}
    </div>
  );
}
