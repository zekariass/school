"use client";

import { CalendarClockIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { Link } from "@/i18n/navigation";
import type { Assignment } from "@/lib/assignments/types";
import { DueBadge, StatusBadge } from "./badges";

/**
 * One assignment in a teacher's list: title, type and subject, the deadline on the school's clock, the audience and the
 * status in words. The whole card is one link to the assignment's page (its roster and review).
 */
export function AssignmentCard({ assignment, href, timeZone }: { assignment: Assignment; href: string; timeZone?: string }) {
  const t = useTranslations("school.assignments");
  const format = useFormatInstant(timeZone);
  return (
    <li>
      <Link
        href={href}
        className="flex min-h-11 flex-col gap-2 rounded-2xl border bg-card p-4 transition-colors hover:bg-accent/50 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
        data-testid="assignment-card"
      >
        <span className="flex flex-wrap items-center gap-2">
          <StatusBadge status={assignment.status} />
          {assignment.status === "PUBLISHED" ? <DueBadge dueAt={assignment.dueAt} /> : null}
        </span>
        <span className="text-lg font-bold">{assignment.title}</span>
        <span className="text-sm text-muted-foreground">
          {t(`types.${assignment.assignmentType}`)}
          {assignment.subjectName ? ` · ${assignment.subjectName}` : ""}
        </span>
        <span className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
          <span className="inline-flex items-center gap-1.5">
            <CalendarClockIcon className="size-4" aria-hidden />
            {assignment.dueAt ? t("card.due", { when: format(assignment.dueAt) }) : t("card.noDue")}
          </span>
          <span className="inline-flex items-center gap-1.5">
            <UsersIcon className="size-4" aria-hidden />
            {assignment.assignedToAll ? t("card.wholeClass") : t("card.someStudents", { count: assignment.targetStudentIds?.length ?? 0 })}
          </span>
        </span>
      </Link>
    </li>
  );
}
