"use client";

import { TriangleAlertIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import type { ReactNode } from "react";
import { periodLabel } from "@/lib/timetable/lessons";
import type { NameIndex } from "@/lib/timetable/lookups";
import type { BellPeriod, UnavailableTeacher } from "@/lib/timetable/queries";
import { weekdayName } from "@/lib/timetable/week";

/**
 * Teachers of a lesson that the school marked unavailable in its weekday and period (`entries/check` answers `unavailable`, and a
 * write answers 409 `timetable.teacher_unavailable` with the same list). It is a warning, not a clash: the lesson can still be placed
 * when the school knows better, which `children` offers (an acknowledgement or a "place anyway" button). The words are ours; which
 * teachers are unavailable is the API's answer.
 */
export function UnavailableNotice({
  unavailable,
  periods,
  names,
  title,
  children,
}: {
  unavailable: readonly UnavailableTeacher[];
  periods: readonly BellPeriod[];
  names: NameIndex;
  title?: string;
  children?: ReactNode;
}) {
  const t = useTranslations("school.timetable.unavailable");
  const locale = useLocale();
  if (unavailable.length === 0) return null;
  return (
    <div role="alert" className="flex flex-col gap-2 rounded-2xl border border-destructive/40 bg-muted/50 p-3 text-sm" data-testid="unavailable-notice">
      <p className="flex items-center gap-2 font-semibold">
        <TriangleAlertIcon className="size-4 shrink-0 text-destructive" aria-hidden />
        {title ?? t("title")}
      </p>
      <ul className="flex flex-col gap-1 ps-6">
        {unavailable.map((u, index) => {
          const teacher = names.teacherName(u.teacherId) ?? t("someTeacher");
          const day = weekdayName(u.weekday, locale);
          const period = u.periodNo === undefined || u.periodNo === null ? undefined : periods.find((p) => p.periodNo === u.periodNo);
          const label = period ? (periodLabel(period.labels, locale) ?? t("periodNo", { n: period.periodNo })) : u.periodNo != null ? t("periodNo", { n: u.periodNo }) : null;
          return (
            <li key={`${u.teacherId}-${u.periodNo ?? "day"}-${index}`}>{label ? t("detail", { teacher, day, period: label }) : t("detailDay", { teacher, day })}</li>
          );
        })}
      </ul>
      {children}
    </div>
  );
}
