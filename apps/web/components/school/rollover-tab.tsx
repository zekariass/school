"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ArrowRightIcon,
  ChevronDownIcon,
  PrinterIcon,
  ChevronRightIcon,
  GraduationCapIcon,
  RefreshCwIcon,
  RepeatIcon,
  SchoolIcon,
  SquarePlusIcon,
  TrendingUpIcon,
  TriangleAlertIcon,
} from "lucide-react";
import { useTranslations } from "next-intl";
import { useMemo, useRef, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { ApiRequestError, unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { createAttemptTracker } from "@/lib/console/idempotency";
import { errorMessage } from "@/lib/console/errors";
import { fetchGrades, fetchRoster, fetchYears, sk } from "@/lib/school/queries";
import {
  canResume,
  choicesFingerprint,
  classSkipReason,
  commitProblem,
  conflictCode,
  emptyChoices,
  hasWork,
  orderedClasses,
  placesInClass,
  previewBody,
  previewIsStale,
  setClassChoice,
  studentSkipReason,
  toggleHeldBack,
  yearsReady,
  type PlannedClass,
  type RolloverChoices,
  type RolloverJob,
  type RolloverPreview,
  type StudentPlace,
} from "@/lib/school/rollover";
import { BulkCodesDialog } from "./bulk-codes-dialog";
import { ConfirmDialog } from "./confirm-dialog";
import { CheckboxField, SelectField } from "./fields";
import { FormCard } from "./form-card";
import { useSchool } from "./school-context";
import { StatTile } from "./stat-tile";

const rolloversKey = (schoolId: string) => ["school", schoolId, "rollovers"] as const;

/**
 * The year-end rollover (U-13): choose the old and the new year, preview what the API plans (who moves up, who repeats the grade,
 * who graduates, which classes are created or reused, what is skipped), adjust the held-back students and the classes, and carry
 * it out. The API decides and checks everything (`school.academic.manage`); a commit whose plan no longer matches the preview is
 * refused (409 `rollover.plan_changed`) and a job that stopped half way is continued by committing it again.
 */
export function RolloverTab() {
  const t = useTranslations("school.academic.rollover");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const years = useQuery({ queryKey: sk.years(school.id), queryFn: () => fetchYears(school.id) });
  const grades = useQuery({ queryKey: sk.grades(school.id), queryFn: () => fetchGrades(school.id) });
  const jobs = useQuery({
    queryKey: rolloversKey(school.id),
    queryFn: async () =>
      unwrap(await getBrowserApi().GET("/api/v1/schools/{schoolId}/rollovers", { params: { path: { schoolId: school.id } } })),
  });

  const current = years.data?.find((y) => y.current);
  const [choices, setChoices] = useState<RolloverChoices | null>(null);
  // Until the administrator picks, the old year is the current one.
  const active = choices ?? emptyChoices(current?.id ?? "", "");
  const [preview, setPreview] = useState<{ data: RolloverPreview; fingerprint: string } | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [done, setDone] = useState<RolloverJob | null>(null);
  const tracker = useRef(createAttemptTracker());

  const runPreview = useMutation({
    mutationFn: async (next: RolloverChoices) => {
      const body = previewBody(next);
      const fingerprint = choicesFingerprint(next);
      const key = tracker.current.begin(fingerprint);
      try {
        const data = unwrap(
          await getBrowserApi().POST("/api/v1/schools/{schoolId}/rollovers/preview", {
            params: { path: { schoolId: school.id } },
            body,
            headers: { "Idempotency-Key": key },
          }),
        );
        tracker.current.succeeded();
        return { data, fingerprint };
      } catch (error) {
        tracker.current.failed(error instanceof ApiRequestError ? error.status : undefined);
        throw error;
      }
    },
    onSuccess: (result) => {
      setPreview(result);
      setDone(null);
      void queryClient.invalidateQueries({ queryKey: rolloversKey(school.id) });
    },
  });

  const commit = useMutation({
    mutationFn: async (jobId: string) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/rollovers/{jobId}/commit", {
          params: { path: { schoolId: school.id, jobId } },
        }),
      ),
    onSuccess: (job) => {
      setConfirming(false);
      setDone(job);
      setPreview(null);
      void Promise.all(
        [rolloversKey(school.id), sk.classes(school.id), sk.students(school.id), sk.summary(school.id)].map((queryKey) =>
          queryClient.invalidateQueries({ queryKey }),
        ),
      );
    },
    onError: () => {
      setConfirming(false);
      void queryClient.invalidateQueries({ queryKey: rolloversKey(school.id) });
    },
  });

  const update = (next: RolloverChoices) => setChoices(next);
  const stale = preview ? previewIsStale(preview.fingerprint, active) : false;
  const yearName = (id: string) => years.data?.find((y) => y.id === id)?.name ?? "";

  if (years.isPending) return <LoadingRows rows={3} />;
  if (years.isError) return <ErrorNotice message={errorMessage(years.error, t("loadFailed"))} onRetry={() => void years.refetch()} />;
  if (years.data.length < 2) return <EmptyNotice icon={SchoolIcon}>{t("needTwoYears")}</EmptyNotice>;

  const yearOptions = years.data.map((y) => ({ value: y.id, label: y.current ? t("currentYear", { name: y.name }) : y.name }));
  const problem = commit.isError ? commitProblem(commit.error) : null;

  return (
    <div className="flex flex-col gap-5">
      <p className="text-muted-foreground">{t("intro")}</p>

      <FormCard step={1} title={t("step1")} hint={t("step1Hint")}>
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label={t("fromYear")}
            value={active.fromYearId}
            onChange={(fromYearId) => update({ ...emptyChoices(fromYearId, active.toYearId), copyLeadTeacher: active.copyLeadTeacher })}
            options={yearOptions}
            placeholder={t("chooseYear")}
          />
          <SelectField
            label={t("toYear")}
            value={active.toYearId}
            onChange={(toYearId) => update({ ...active, toYearId })}
            options={yearOptions.filter((o) => o.value !== active.fromYearId)}
            placeholder={t("chooseYear")}
          />
        </div>
        <CheckboxField
          label={t("copyLeadTeacher")}
          hint={t("copyLeadTeacherHint")}
          checked={active.copyLeadTeacher}
          onChange={(copyLeadTeacher) => update({ ...active, copyLeadTeacher })}
        />
        <div className="flex flex-wrap items-center gap-3">
          <Button disabled={!yearsReady(active) || runPreview.isPending} onClick={() => runPreview.mutate(active)}>
            <RefreshCwIcon className="size-4" aria-hidden />
            {preview ? t("previewAgain") : t("preview")}
          </Button>
          {runPreview.isPending ? (
            <span role="status" className="text-sm text-muted-foreground">
              {t("previewing")}
            </span>
          ) : null}
        </div>
        {runPreview.isError ? (
          <p role="alert" className="text-sm text-destructive">
            {errorMessage(runPreview.error, t("previewFailed"))}
          </p>
        ) : null}
      </FormCard>

      {preview ? (
        <PlanCard
          preview={preview.data}
          choices={active}
          stale={stale}
          grades={grades.data ?? []}
          onChange={update}
          onRefresh={() => runPreview.mutate(active)}
          refreshing={runPreview.isPending}
        />
      ) : null}

      {preview ? (
        <FormCard step={3} title={t("step3")} hint={t("step3Hint")}>
          {stale ? (
            <p role="status" className="text-sm font-semibold">
              {t("staleBeforeCommit")}
            </p>
          ) : !hasWork(preview.data.plan) ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("nothingToMove")}
            </p>
          ) : null}
          {problem ? (
            <p role="alert" className="text-sm text-destructive">
              {problem === "other" ? errorMessage(commit.error, t("commitFailed")) : t(`problem.${problem}`)}
            </p>
          ) : null}
          <Button
            className="self-start"
            disabled={stale || !hasWork(preview.data.plan) || commit.isPending}
            onClick={() => setConfirming(true)}
          >
            <ArrowRightIcon className="size-4 rtl:rotate-180" aria-hidden />
            {t("commit", { year: yearName(preview.data.toYearId) })}
          </Button>
        </FormCard>
      ) : null}

      {done ? <ResultCard job={done} toYear={yearName(done.toYearId)} /> : null}

      <History
        jobs={jobs}
        yearName={yearName}
        resuming={commit.isPending}
        onResume={(jobId) => commit.mutate(jobId)}
      />

      {confirming && preview ? (
        <ConfirmDialog
          destructive={false}
          title={t("confirmTitle", { from: yearName(preview.data.fromYearId), to: yearName(preview.data.toYearId) })}
          description={t("confirmBody", {
            promoted: preview.data.plan.totals.promoted,
            heldBack: preview.data.plan.totals.heldBack,
            graduating: preview.data.plan.totals.graduating,
          })}
          confirmLabel={t("confirm")}
          pending={commit.isPending}
          onConfirm={() => commit.mutate(preview.data.jobId)}
          onClose={() => setConfirming(false)}
        />
      ) : null}
    </div>
  );
}

function PlanCard({
  preview,
  choices,
  stale,
  grades,
  onChange,
  onRefresh,
  refreshing,
}: {
  preview: RolloverPreview;
  choices: RolloverChoices;
  stale: boolean;
  grades: { id: string; name: string }[];
  onChange: (next: RolloverChoices) => void;
  onRefresh: () => void;
  refreshing: boolean;
}) {
  const t = useTranslations("school.academic.rollover");
  const { plan } = preview;
  const classes = useMemo(() => orderedClasses(plan), [plan]);
  return (
    <FormCard step={2} title={t("step2")} hint={t("step2Hint")}>
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
        <StatTile icon={TrendingUpIcon} tone="meadow" value={plan.totals.promoted} label={t("totals.promoted")} />
        <StatTile icon={RepeatIcon} tone="sunshine" value={plan.totals.heldBack} label={t("totals.heldBack")} />
        <StatTile icon={GraduationCapIcon} tone="grape" value={plan.totals.graduating} label={t("totals.graduating")} />
        <StatTile icon={SquarePlusIcon} tone="sky" value={plan.totals.classesToCreate} label={t("totals.classesToCreate")} />
        <StatTile icon={SchoolIcon} tone="sky" value={plan.totals.classesToReuse} label={t("totals.classesToReuse")} />
        <StatTile icon={TriangleAlertIcon} tone="coral" value={plan.totals.skippedStudents} label={t("totals.skipped")} />
      </div>

      {stale ? (
        <div role="status" className="flex flex-wrap items-center gap-3 rounded-lg border border-dashed p-3">
          <p className="text-sm font-semibold">{t("stale")}</p>
          <Button size="sm" variant="outline" disabled={refreshing} onClick={onRefresh}>
            <RefreshCwIcon className="size-4" aria-hidden />
            {t("previewAgain")}
          </Button>
        </div>
      ) : null}

      {plan.conflicts.length > 0 ? (
        <section aria-label={t("conflictsTitle")} className="flex flex-col gap-1 rounded-lg bg-muted p-3">
          <h3 className="font-bold">{t("conflictsTitle")}</h3>
          <ul className="list-inside list-disc text-sm">
            {[...new Set(plan.conflicts.map((c) => conflictCode(c.code)))].map((code) => (
              <li key={code}>
                {t(`conflict.${code}`, { count: plan.conflicts.filter((c) => conflictCode(c.code) === code).length })}
              </li>
            ))}
          </ul>
        </section>
      ) : null}

      <ul className="flex flex-col gap-3">
        {classes.map((planned) => (
          <li key={planned.sourceClassId}>
            <ClassRow planned={planned} choices={choices} grades={grades} onChange={onChange} />
          </li>
        ))}
      </ul>
    </FormCard>
  );
}

function ClassRow({
  planned,
  choices,
  grades,
  onChange,
}: {
  planned: PlannedClass;
  choices: RolloverChoices;
  grades: { id: string; name: string }[];
  onChange: (next: RolloverChoices) => void;
}) {
  const t = useTranslations("school.academic.rollover");
  const { school } = useSchool();
  const [open, setOpen] = useState(false);
  const choice = choices.overrides[planned.sourceClassId] ?? {};
  const promote = planned.moves.find((m) => m.kind === "PROMOTE");
  const graduates = planned.moves.find((m) => m.kind === "GRADUATE");
  const moving = planned.moves.reduce((n, m) => n + m.studentIds.length, 0);
  const summary =
    planned.status === "SKIPPED"
      ? t(`classSkip.${classSkipReason(planned.skipReason)}`)
      : planned.status === "EMPTY"
        ? t("classEmpty")
        : promote
          ? t("classTo", { name: promote.targetClassName ?? "", grade: promote.targetGradeLevelName ?? "" })
          : graduates
            ? t("classGraduates")
            : "";
  const panelId = `rollover-${planned.sourceClassId}`;

  return (
    <div className="flex flex-col gap-3 rounded-lg border p-3">
      <button
        type="button"
        aria-expanded={open}
        aria-controls={panelId}
        onClick={() => setOpen(!open)}
        className="flex min-h-11 items-center gap-2 rounded-md text-start outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background"
      >
        {open ? (
          <ChevronDownIcon className="size-5 shrink-0" aria-hidden />
        ) : (
          <ChevronRightIcon className="size-5 shrink-0 rtl:rotate-180" aria-hidden />
        )}
        <span className="min-w-0 flex-1">
          <span className="block font-bold">
            {planned.name}
            {planned.gradeLevelName ? <span className="font-normal text-muted-foreground"> · {planned.gradeLevelName}</span> : null}
          </span>
          <span className="block text-sm text-muted-foreground">{summary}</span>
        </span>
        <Badge variant={planned.status === "PLANNED" ? "secondary" : "outline"}>{t("studentsMoving", { count: moving })}</Badge>
      </button>

      {open ? (
        <div id={panelId} className="flex flex-col gap-4 ps-7">
          <CheckboxField
            label={t("skipClass")}
            hint={t("skipClassHint")}
            checked={!!choice.skip}
            onChange={(skip) => onChange(setClassChoice(choices, planned.sourceClassId, { skip }))}
          />
          {!choice.skip && planned.status !== "SKIPPED" && !graduates ? (
            <div className="grid gap-4 sm:grid-cols-2">
              <FormField label={t("newName")} hint={t("newNameHint", { name: promote?.targetClassName ?? planned.name })}>
                {(field) => (
                  <Input
                    {...field}
                    value={choice.name ?? ""}
                    placeholder={promote?.targetClassName ?? ""}
                    maxLength={100}
                    onChange={(e) => onChange(setClassChoice(choices, planned.sourceClassId, { name: e.target.value }))}
                  />
                )}
              </FormField>
              <SelectField
                label={t("targetGrade")}
                value={choice.targetGradeLevelId ?? ""}
                onChange={(targetGradeLevelId) => onChange(setClassChoice(choices, planned.sourceClassId, { targetGradeLevelId }))}
                options={grades.map((g) => ({ value: g.id, label: g.name }))}
                noneLabel={t("nextGrade")}
              />
            </div>
          ) : null}
          {planned.status !== "SKIPPED" ? (
            <Students schoolId={school.id} planned={planned} choices={choices} onChange={onChange} />
          ) : null}
        </div>
      ) : null}
    </div>
  );
}

/** The old class's roster with where each student goes, and the "repeats the grade" choice. Names come from the roster. */
function Students({
  schoolId,
  planned,
  choices,
  onChange,
}: {
  schoolId: string;
  planned: PlannedClass;
  choices: RolloverChoices;
  onChange: (next: RolloverChoices) => void;
}) {
  const t = useTranslations("school.academic.rollover");
  const roster = useQuery({
    queryKey: sk.classRoster(schoolId, planned.sourceClassId),
    queryFn: () => fetchRoster(schoolId, planned.sourceClassId),
  });
  const places = useMemo(() => placesInClass(planned), [planned]);
  if (roster.isPending) return <LoadingRows rows={2} />;
  if (roster.isError) return <ErrorNotice message={errorMessage(roster.error, t("rosterFailed"))} onRetry={() => void roster.refetch()} />;
  if (roster.data.length === 0) return <p className="text-sm text-muted-foreground">{t("noStudents")}</p>;

  return (
    <ul aria-label={t("studentsOf", { name: planned.name })} className="flex flex-col divide-y rounded-lg border">
      {roster.data.map((student) => {
        const place = places.get(student.studentId);
        const held = choices.heldBack.includes(student.studentId);
        return (
          <li key={student.studentId} className="flex flex-wrap items-center gap-3 p-3">
            <span className="min-w-0 flex-1">
              <span className="block font-semibold">{student.displayName}</span>
              <span className="block text-sm text-muted-foreground">{placeText(t, place)}</span>
            </span>
            {place?.kind !== "SKIPPED" ? (
              <CheckboxField
                label={t("repeatsGrade")}
                checked={held}
                onChange={() => onChange(toggleHeldBack(choices, student.studentId))}
              />
            ) : null}
          </li>
        );
      })}
    </ul>
  );
}

function placeText(t: ReturnType<typeof useTranslations<"school.academic.rollover">>, place: StudentPlace | undefined): string {
  if (!place) return t("place.unknown");
  switch (place.kind) {
    case "PROMOTE":
      return t("place.promote", { name: place.targetClassName ?? "" });
    case "REPEAT":
      return t("place.repeat", { name: place.targetClassName ?? "" });
    case "GRADUATE":
      return t("place.graduate");
    case "SKIPPED":
      return t(`studentSkip.${studentSkipReason(place.reason)}`);
  }
}

function ResultCard({ job, toYear }: { job: RolloverJob; toYear: string }) {
  const t = useTranslations("school.academic.rollover");
  const [printing, setPrinting] = useState(false);
  return (
    <section role="status" aria-label={t("doneTitle")} className="flex flex-col gap-3 rounded-lg border bg-card p-5">
      <h2 className="text-lg font-extrabold">{t("doneTitle")}</h2>
      <p>
        {t("doneBody", {
          promoted: job.result.promoted,
          heldBack: job.result.heldBack,
          graduated: job.result.graduated,
          created: job.result.classesCreated,
          reused: job.result.classesReused,
        })}
      </p>
      <p className="text-sm text-muted-foreground">{t("doneNext", { year: toYear })}</p>
      <Button className="self-start" variant="outline" onClick={() => setPrinting(true)}>
        <PrinterIcon className="size-4" aria-hidden />
        {t("printCodes")}
      </Button>
      {printing ? <BulkCodesDialog yearId={job.toYearId} onClose={() => setPrinting(false)} /> : null}
    </section>
  );
}

function History({
  jobs,
  yearName,
  resuming,
  onResume,
}: {
  jobs: { isPending: boolean; isError: boolean; data?: RolloverJob[] | undefined };
  yearName: (id: string) => string;
  resuming: boolean;
  onResume: (jobId: string) => void;
}) {
  const t = useTranslations("school.academic.rollover");
  const format = useFormatInstant();
  // Only moves that ran: a preview (and one a newer preview replaced) moved nobody.
  const shown = (jobs.data ?? []).filter((job) => job.status === "COMMITTING" || job.status === "COMPLETED");
  if (jobs.isPending || jobs.isError || shown.length === 0) return null;
  return (
    <section aria-label={t("historyTitle")} className="flex flex-col gap-3">
      <h2 className="text-lg font-extrabold">{t("historyTitle")}</h2>
      <ul className="flex flex-col gap-2">
        {shown.map((job) => (
          <li key={job.id} className="flex flex-wrap items-center gap-3 rounded-lg border p-3">
            <span className="min-w-0 flex-1">
              <span className="block font-semibold">
                {yearName(job.fromYearId)} → {yearName(job.toYearId)}
              </span>
              <span className="block text-sm text-muted-foreground">
                {format(job.completedAt ?? job.startedAt ?? job.createdAt)} ·{" "}
                {t("historyCounts", { promoted: job.result.promoted, heldBack: job.result.heldBack, graduated: job.result.graduated })}
              </span>
            </span>
            <Badge variant={job.status === "COMPLETED" ? "success" : "outline"}>{t(`status.${job.status}`)}</Badge>
            {canResume(job) ? (
              <Button size="sm" disabled={resuming} onClick={() => onResume(job.id)}>
                {t("resume")}
              </Button>
            ) : null}
          </li>
        ))}
      </ul>
    </section>
  );
}
