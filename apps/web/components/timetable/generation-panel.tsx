"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AlertTriangleIcon, CheckCircle2Icon, LayersIcon, LockIcon, WandSparklesIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef } from "react";
import { toast } from "sonner";
import { useSaverIntervalFn } from "@/components/data-saver";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { GENERATION_POLL_MS, hasActiveJob, improvementPercent, isActive, latestJob, resultNumbers, sortUnplaced } from "@/lib/timetable/generator";
import {
  cancelGeneration,
  fetchGenerationJobs,
  refreshAfterLessonChange,
  TIMETABLE_GC_MS,
  tk,
  type GenerationJob,
  type GenerationSummary,
  type UnplacedLessons,
  type Version,
} from "@/lib/timetable/queries";

/**
 * The runs of the generator on one version: the newest one with its progress (while it is going) or its result (the lessons
 * placed, the ones that could not be and why, the score), and Cancel while it runs. The page polls only while a run is active.
 * Everything shown is what the API sent; names of classes, subjects and teachers are in TanStack memory only.
 */
export function GenerationPanel({ version, draft, onGenerate }: { version: Version; draft: boolean; onGenerate: () => void }) {
  const t = useTranslations("school.timetable.generator.panel");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const interval = useSaverIntervalFn((query: { state: { data: readonly GenerationJob[] | undefined } }) =>
    hasActiveJob(query.state.data) ? GENERATION_POLL_MS : false,
  );
  const jobs = useQuery({
    queryKey: tk.generationJobs(school.id, version.id),
    queryFn: () => fetchGenerationJobs(school.id, version.id),
    gcTime: TIMETABLE_GC_MS,
    refetchInterval: interval,
  });
  const job = latestJob(jobs.data);

  // When a run that this page watched ends, the draft may have changed: refresh its lessons, coverage and lesson count, once per run.
  const watched = useRef<string | null>(null);
  useEffect(() => {
    if (!job) return;
    if (isActive(job)) {
      watched.current = job.id;
    } else if (watched.current === job.id) {
      watched.current = null;
      if (job.status === "COMPLETED") void refreshAfterLessonChange(queryClient, school.id, version.id);
    }
  }, [job, queryClient, school.id, version.id]);

  const cancel = useMutation({
    mutationFn: (id: string) => cancelGeneration(school.id, id),
    onSuccess: async () => {
      toast.success(t("cancelRequested"));
      await queryClient.invalidateQueries({ queryKey: tk.generationJobs(school.id, version.id) });
    },
    onError: (error) => toast.error(errorMessage(error, t("cancelFailed"))),
  });

  if (jobs.isPending) return <LoadingRows rows={3} />;
  if (jobs.isError) return <ErrorNotice message={errorMessage(jobs.error, t("loadFailed"))} onRetry={() => void jobs.refetch()} />;
  if (!job) {
    return (
      <EmptyNotice
        icon={WandSparklesIcon}
        action={
          draft ? (
            <Button onClick={onGenerate}>
              <WandSparklesIcon className="size-4" aria-hidden />
              {t("generate")}
            </Button>
          ) : undefined
        }
      >
        {draft ? t("empty") : t("emptyNotDraft")}
      </EmptyNotice>
    );
  }
  return (
    <div className="flex flex-col gap-4">
      <p className="text-muted-foreground">{t("intro")}</p>
      <JobCard job={job} draft={draft} onGenerate={onGenerate} onCancel={() => cancel.mutate(job.id)} cancelling={cancel.isPending} />
      {job.status === "COMPLETED" && job.summary ? <Result summary={job.summary} /> : null}
      {job.status === "FAILED" ? <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm text-destructive">{failureText(t, job.failureCode)}</p> : null}
    </div>
  );
}

const PHASES = ["load", "construct", "improve", "save"] as const;

/** The phase the API names, when this page has a sentence for it. */
function phaseOf(value: string | undefined | null): (typeof PHASES)[number] | null {
  return PHASES.find((p) => p === value) ?? null;
}

function failureText(t: ReturnType<typeof useTranslations>, code: string | undefined | null): string {
  switch (code) {
    case "no_lesson_periods":
    case "no_requirements":
    case "draft_changed":
    case "version_not_draft":
    case "interrupted":
      return t(`failures.${code}`);
    default:
      return t("failures.internal");
  }
}

function JobCard({ job, draft, onGenerate, onCancel, cancelling }: { job: GenerationJob; draft: boolean; onGenerate: () => void; onCancel: () => void; cancelling: boolean }) {
  const t = useTranslations("school.timetable.generator.panel");
  const active = isActive(job);
  const phase = phaseOf(job.phase);
  return (
    <div className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="generation-job">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <Badge variant={job.status === "COMPLETED" ? "default" : "outline"}>{t(`status.${job.status}`)}</Badge>
          {active && phase ? <span className="text-sm text-muted-foreground">{t(`phase.${phase}`)}</span> : null}
          {job.cancelRequested && active ? <span className="text-sm text-muted-foreground">{t("cancelling")}</span> : null}
        </div>
        <div className="flex flex-wrap gap-2">
          {active ? (
            <Button variant="outline" onClick={onCancel} disabled={cancelling || job.cancelRequested}>
              {t("cancel")}
            </Button>
          ) : draft ? (
            <Button variant="outline" onClick={onGenerate}>
              <WandSparklesIcon className="size-4" aria-hidden />
              {t("again")}
            </Button>
          ) : null}
        </div>
      </div>
      {active ? (
        <div className="flex flex-col gap-1">
          <div role="progressbar" aria-label={t("progress")} aria-valuemin={0} aria-valuemax={100} aria-valuenow={job.progress} className="h-2.5 overflow-hidden rounded-full bg-muted">
            <div className="h-full rounded-full bg-primary motion-safe:transition-[width]" style={{ width: `${job.progress}%` }} />
          </div>
          <p className="text-sm text-muted-foreground tabular-nums">{t("percent", { value: job.progress })}</p>
        </div>
      ) : null}
    </div>
  );
}

function Result({ summary }: { summary: GenerationSummary }) {
  const t = useTranslations("school.timetable.generator.result");
  const numbers = resultNumbers(summary);
  const improved = improvementPercent(summary);
  const unplaced = sortUnplaced(summary.unplaced);
  return (
    <div className="flex flex-col gap-4" data-testid="generation-result">
      <div className="grid gap-3 sm:grid-cols-3">
        <StatTile icon={CheckCircle2Icon} tone="meadow" value={numbers.placed} label={t("placed")} testId="stat-placed" />
        <StatTile icon={AlertTriangleIcon} tone={numbers.complete ? "grape" : "coral"} value={numbers.unplaced} label={t("unplaced")} testId="stat-unplaced" />
        <StatTile icon={LockIcon} tone="sky" value={numbers.kept} label={t("kept")} testId="stat-kept" />
      </div>
      <p className="text-sm text-muted-foreground" data-testid="generation-score">
        {t("score", { penalty: summary.penalty.total, improved })}
      </p>
      <ul className="flex flex-col gap-1 text-sm text-muted-foreground">
        {summary.splitDoubles > 0 ? <li>{t("splitDoubles", { count: summary.splitDoubles })}</li> : null}
        {summary.lessonsWithoutTeacher > 0 ? <li>{t("withoutTeacher", { count: summary.lessonsWithoutTeacher })}</li> : null}
        {summary.skippedRequirements > 0 ? <li>{t("skipped", { count: summary.skippedRequirements })}</li> : null}
        {summary.timeLimitReached ? <li>{t("timeLimitReached")}</li> : null}
      </ul>
      {numbers.complete ? (
        <p role="status" className="rounded-2xl bg-muted p-3 text-sm">
          {t("complete")}
        </p>
      ) : (
        <section aria-labelledby="unplaced-title" className="flex flex-col gap-2">
          <h3 id="unplaced-title" className="flex items-center gap-2 font-bold">
            <LayersIcon className="size-4" aria-hidden />
            {t("unplacedTitle")}
          </h3>
          <p className="text-sm text-muted-foreground">{t("unplacedHint")}</p>
          <ul className="flex flex-col gap-2" data-testid="unplaced-list">
            {unplaced.map((item) => (
              <UnplacedRow key={`${item.classId}-${item.subjectId}-${item.teacherId ?? "none"}`} item={item} />
            ))}
          </ul>
        </section>
      )}
    </div>
  );
}

function UnplacedRow({ item }: { item: UnplacedLessons }) {
  const t = useTranslations("school.timetable.generator");
  const unknown = t("result.unknown");
  return (
    <li className="rounded-2xl border bg-card p-3">
      <p className="font-bold">
        {t("result.row", { class: item.className ?? unknown, subject: item.subjectName ?? unknown, count: item.lessons })}
      </p>
      <p className="text-sm text-muted-foreground">
        {t(`reasons.${item.reason}`, { teacher: item.teacherName ?? t("result.noTeacher"), class: item.className ?? unknown, subject: item.subjectName ?? unknown, a: item.a, b: item.b })}
      </p>
    </li>
  );
}
