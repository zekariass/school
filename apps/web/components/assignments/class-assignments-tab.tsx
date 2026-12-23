"use client";

import { ClipboardListIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { workspaceAssignmentPath } from "@/lib/assignments/paths";
import type { AssignmentStatus } from "@/lib/assignments/types";
import { isFeatureOff, offersNewAssignment } from "@/lib/assignments/view";
import { cn } from "@/lib/utils";
import { AssignmentCard } from "./assignment-card";
import { AssignmentFormDialog } from "./assignment-form";
import { useClassAssignments } from "./use-assignments";
import { ChipCheck } from "@/components/ui/chip";

const FILTERS: readonly (AssignmentStatus | "ALL")[] = ["ALL", "DRAFT", "SCHEDULED", "PUBLISHED", "CLOSED", "ARCHIVED"];

/**
 * Whether the class page offers the Assignments tab: the first page of the class's list is asked once (the same query the tab
 * uses) and the tab is shown unless the API says the school has not turned assignments on. While the answer is not in, the tab
 * is not shown.
 */
export function useAssignmentsTab(schoolId: string, classId: string): boolean {
  const { query } = useClassAssignments(schoolId, classId);
  return query.isSuccess || (query.isError && !isFeatureOff(query.error));
}

/**
 * The class's assignments as the API lets this caller see them (drafts only for the teachers who set the work), newest first,
 * with a status filter. "New assignment" opens the form. Nothing is filtered or guessed here.
 */
export function ClassAssignmentsTab({
  classId,
  subjectIds,
  membership,
}: {
  classId: string;
  subjectIds: readonly string[];
  membership: { myMembership?: string | null; myTeacherRole?: string | null };
}) {
  const t = useTranslations("school.assignments");
  const { school } = useSchool();
  const [filter, setFilter] = useState<AssignmentStatus | "ALL">("ALL");
  const [creating, setCreating] = useState(false);
  const { query, items } = useClassAssignments(school.id, classId, filter === "ALL" ? undefined : filter);
  const canCreate = offersNewAssignment(membership);

  return (
    <section aria-labelledby="class-assignments-title" className="flex flex-col gap-4" data-testid="class-assignments">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 id="class-assignments-title" className="text-title2">
            {t("tab.title")}
          </h2>
          <p className="text-sm text-muted-foreground">{t("tab.help")}</p>
        </div>
        {canCreate ? (
          <Button type="button" onClick={() => setCreating(true)} data-testid="assignment-new">
            <PlusIcon aria-hidden />
            {t("tab.new")}
          </Button>
        ) : null}
      </div>

      <div role="group" aria-label={t("tab.filter")} className="flex flex-wrap gap-2">
        {FILTERS.map((value) => (
          <button
            key={value}
            type="button"
            aria-pressed={filter === value}
            onClick={() => setFilter(value)}
            data-testid={`assignment-filter-${value}`}
            className={cn("inline-flex min-h-10 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", filter === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
          >
            <ChipCheck selected={filter === value} />
            {value === "ALL" ? t("tab.all") : t(`status.${value}`)}
          </button>
        ))}
      </div>

      {query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError ? (
        isFeatureOff(query.error) ? (
          <EmptyNotice icon={ClipboardListIcon}>{t("off")}</EmptyNotice>
        ) : (
          <ErrorNotice message={errorMessage(query.error, t("tab.loadFailed"))} onRetry={() => void query.refetch()} />
        )
      ) : items.length === 0 ? (
        <EmptyNotice
          icon={ClipboardListIcon}
          action={
            canCreate && filter === "ALL" ? (
              <Button type="button" variant="outline" onClick={() => setCreating(true)}>
                <PlusIcon aria-hidden />
                {t("tab.new")}
              </Button>
            ) : undefined
          }
        >
          {t(filter === "ALL" ? "tab.empty" : "tab.emptyFiltered")}
        </EmptyNotice>
      ) : (
        <div className="flex flex-col gap-3">
          <ul className="grid gap-3 md:grid-cols-2">
            {items.map((assignment) => (
              <AssignmentCard key={assignment.id} assignment={assignment} href={workspaceAssignmentPath(school.slug, assignment.id)} timeZone={school.timezone} />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </div>
      )}

      {creating ? <AssignmentFormDialog schoolId={school.id} timeZone={school.timezone} mode={{ kind: "create", classId }} subjectIds={subjectIds} onClose={() => setCreating(false)} /> : null}
    </section>
  );
}
