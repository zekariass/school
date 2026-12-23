"use client";

import { ListChecksIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { progressOf, STATUSES } from "@/lib/grading/view";
import type { Assessment, AssessmentStatus } from "@/lib/grading/types";
import type { AcademicPeriod, Subject } from "@/lib/school/queries";
import { cn } from "@/lib/utils";
import { AssessmentDialog } from "./assessment-dialog";
import { StatusBadge } from "./badges";
import { useAssessments } from "./use-grading";
import { ChipCheck } from "@/components/ui/chip";

/**
 * The class's assessments as the API lets this caller see them, with a status filter. A card opens the assessment's page in a
 * dialog (edit, publish, take back, delete, objectives). Counts and statuses are the API's; nothing is filtered here.
 */
export function AssessmentsList({
  schoolId,
  classId,
  subjectNames,
  periodNames,
  canManage,
  subjects,
  periods,
  onNew,
}: {
  schoolId: string;
  classId: string;
  subjectNames: Readonly<Record<string, string>>;
  periodNames: Readonly<Record<string, string>>;
  canManage: boolean;
  subjects: readonly Subject[];
  periods: readonly AcademicPeriod[];
  onNew?: () => void;
}) {
  const t = useTranslations("school.grading");
  const tt = useTranslations("school.grading.types");
  const [filter, setFilter] = useState<AssessmentStatus | "ALL">("ALL");
  const [open, setOpen] = useState<string | null>(null);
  const { query, items } = useAssessments(schoolId, classId, filter === "ALL" ? undefined : filter);

  return (
    <div className="flex flex-col gap-4" data-testid="assessments-list">
      <div role="group" aria-label={t("assessments.filter")} className="flex flex-wrap gap-2">
        {(["ALL", ...STATUSES] as const).map((value) => (
          <button
            key={value}
            type="button"
            aria-pressed={filter === value}
            onClick={() => setFilter(value)}
            data-testid={`assessment-filter-${value}`}
            className={cn("inline-flex min-h-10 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", filter === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
          >
            <ChipCheck selected={filter === value} />
            {value === "ALL" ? t("assessments.all") : t(`status.${value}`)}
          </button>
        ))}
      </div>

      {query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("assessments.loadFailed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice
          icon={ListChecksIcon}
          action={
            onNew && filter === "ALL" ? (
              <Button type="button" variant="outline" onClick={onNew}>
                <PlusIcon aria-hidden />
                {t("tab.new")}
              </Button>
            ) : undefined
          }
        >
          {t(filter === "ALL" ? "assessments.empty" : "assessments.emptyFiltered")}
        </EmptyNotice>
      ) : (
        <div className="flex flex-col gap-3">
          <ul className="grid gap-3 md:grid-cols-2">
            {items.map((assessment) => (
              <AssessmentCard
                key={assessment.id}
                assessment={assessment}
                subjectName={assessment.subjectId ? subjectNames[assessment.subjectId] : undefined}
                periodName={assessment.academicPeriodId ? periodNames[assessment.academicPeriodId] : undefined}
                typeLabel={tt(assessment.assessmentType)}
                onOpen={() => setOpen(assessment.id)}
              />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </div>
      )}

      {open ? (
        <AssessmentDialog schoolId={schoolId} classId={classId} assessmentId={open} canManage={canManage} subjects={subjects} periods={periods} onClose={() => setOpen(null)} />
      ) : null}
    </div>
  );
}

function AssessmentCard({
  assessment,
  subjectName,
  periodName,
  typeLabel,
  onOpen,
}: {
  assessment: Assessment;
  subjectName: string | undefined;
  periodName: string | undefined;
  typeLabel: string;
  onOpen: () => void;
}) {
  const t = useTranslations("school.grading.assessments");
  const progress = progressOf(assessment);
  return (
    <li>
      <button
        type="button"
        onClick={onOpen}
        data-testid="assessment-card"
        className="flex min-h-11 w-full flex-col gap-2 rounded-md border bg-card p-4 text-start transition-colors hover:bg-accent/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
      >
        <span className="flex flex-wrap items-center gap-2">
          <StatusBadge status={assessment.status} />
          <Badge variant="outline">{typeLabel}</Badge>
        </span>
        <span className="text-lg font-bold">{assessment.title}</span>
        <span className="text-sm text-muted-foreground">
          {[subjectName, periodName, assessment.assessedOn].filter(Boolean).join(" · ")}
        </span>
        <span className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
          {assessment.maxScore !== undefined ? <span>{t("max", { max: assessment.maxScore })}</span> : null}
          {assessment.weight ? <span>{t("weight", { weight: assessment.weight })}</span> : null}
          <span data-testid="assessment-progress">{t("progress", { marked: progress.marked, total: progress.of })}</span>
        </span>
      </button>
    </li>
  );
}
