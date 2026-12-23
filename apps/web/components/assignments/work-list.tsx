"use client";

import { CalendarClockIcon, ClipboardListIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { familyDeadline } from "@/lib/assignments/deadline";
import type { StudentAssignmentEntry } from "@/lib/assignments/types";
import { WORK_GROUPS, inGroup, isFeatureOff, type WorkGroup } from "@/lib/assignments/view";
import { cn } from "@/lib/utils";
import { AttemptBadge, DueBadge } from "./badges";
import { useStudentAssignments } from "./use-assignments";
import { ChipCheck } from "@/components/ui/chip";

/**
 * One student's work in one school as the API lists it (only published or closed assignments addressed to the child, with the
 * latest attempt of each): three groups (to do, handed in, done) that only sort what the API sent. Used for the student's own
 * list and for each child of a guardian.
 */
export function WorkList({ schoolId, studentId, hrefFor, testId }: { schoolId: string; studentId: string; hrefFor: (assignment: { id: string; schoolId: string }) => string; testId?: string }) {
  const t = useTranslations("school.assignments");
  const [group, setGroup] = useState<WorkGroup>("todo");
  const { query, entries } = useStudentAssignments(schoolId, studentId);

  if (query.isPending) return <LoadingRows rows={3} />;
  if (query.isError) {
    return isFeatureOff(query.error) ? (
      <EmptyNotice icon={ClipboardListIcon}>{t("off")}</EmptyNotice>
    ) : (
      <ErrorNotice message={errorMessage(query.error, t("work.listFailed"))} onRetry={() => void query.refetch()} />
    );
  }
  const shown = inGroup(entries, group);
  return (
    <div className="flex flex-col gap-4" data-testid={testId ?? "work-list"}>
      <div role="group" aria-label={t("work.groups")} className="flex flex-wrap gap-2">
        {WORK_GROUPS.map((value) => (
          <button
            key={value}
            type="button"
            aria-pressed={group === value}
            onClick={() => setGroup(value)}
            data-testid={`work-group-${value}`}
            className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", group === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
          >
            <ChipCheck selected={group === value} />
            {t(`work.group.${value}`, { count: inGroup(entries, value).length })}
          </button>
        ))}
      </div>
      {shown.length === 0 ? (
        <EmptyNotice icon={ClipboardListIcon}>{t(`work.empty.${group}`)}</EmptyNotice>
      ) : (
        <ul className="grid gap-3 md:grid-cols-2">
          {shown.map((entry) => (
            <WorkCard key={entry.assignment.id} entry={entry} studentId={studentId} href={hrefFor(entry.assignment)} />
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

function WorkCard({ entry, studentId, href }: { entry: StudentAssignmentEntry; studentId: string; href: string }) {
  const t = useTranslations("school.assignments");
  const format = useFormatInstant();
  const { assignment, latest } = entry;
  const deadline = familyDeadline(assignment, studentId);
  return (
    <li>
      <Link
        href={href}
        className="flex min-h-11 flex-col gap-2 rounded-lg border bg-card p-4 transition-colors hover:bg-accent/50 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
        data-testid="work-card"
      >
        <span className="flex flex-wrap items-center gap-2">
          <AttemptBadge latest={latest} />
          {latest?.status === "SUBMITTED" || latest?.status === "RETURNED" ? null : <DueBadge dueAt={deadline?.dueAt} />}
        </span>
        <span className="text-lg font-bold">{assignment.title}</span>
        <span className="text-sm text-muted-foreground">{[t(`types.${assignment.assignmentType}`), assignment.subjectName, assignment.className].filter(Boolean).join(" · ")}</span>
        {deadline ? (
          <span className="inline-flex flex-wrap items-center gap-1.5 text-sm text-muted-foreground">
            <CalendarClockIcon className="size-4" aria-hidden />
            {deadline.dueAt ? t("card.due", { when: format(deadline.dueAt) }) : t("card.noDue")}
            {deadline.extended ? <span className="font-medium text-brand">{t("work.moreTime")}</span> : null}
          </span>
        ) : null}
        {assignment.groupWork ? <span className="text-sm text-muted-foreground">{t("detail.groupWork")}</span> : null}
      </Link>
    </li>
  );
}
