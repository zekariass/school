"use client";

import { TriangleAlertIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { describeClashes } from "@/lib/timetable/clash";
import { periodLabel } from "@/lib/timetable/lessons";
import type { NameIndex } from "@/lib/timetable/lookups";
import type { BellPeriod, Clash, Entry } from "@/lib/timetable/queries";
import { weekdayName } from "@/lib/timetable/week";

/**
 * What a lesson would collide with, as the API reported it (`entries/check`, or the 409 `clashes` of a write): a class, a
 * teacher or a room already in that weekday and period. The words are ours; which clashes exist is the API's answer.
 */
export function ClashNotice({
  clashes,
  entries,
  periods,
  names,
  title,
}: {
  clashes: readonly Clash[];
  entries: readonly Entry[];
  periods: readonly BellPeriod[];
  names: NameIndex;
  title?: string;
}) {
  const t = useTranslations("school.timetable.clash");
  const locale = useLocale();
  if (clashes.length === 0) return null;
  const views = describeClashes(clashes, entries);
  return (
    <div role="alert" className="flex flex-col gap-2 rounded-2xl bg-destructive/10 p-3 text-sm text-destructive" data-testid="clash-notice">
      <p className="flex items-center gap-2 font-semibold">
        <TriangleAlertIcon className="size-4 shrink-0" aria-hidden />
        {title ?? t("title")}
      </p>
      <ul className="flex flex-col gap-1 ps-6">
        {views.map((view, index) => {
          const entry = view.entry;
          if (!entry) return <li key={`${view.entryId}-${index}`}>{t(`generic.${view.kind}`)}</li>;
          const period = periods.find((p) => p.id === entry.periodId);
          const params = {
            class: names.className(entry.classId) ?? t("someClass"),
            subject: names.subjectName(entry.subjectId) ?? t("someSubject"),
            teacher: names.teacherName(view.teacherId) ?? t("someTeacher"),
            room: names.roomName(entry.roomId) ?? t("someRoom"),
            day: weekdayName(entry.weekday, locale),
            period: period ? (periodLabel(period.labels, locale) ?? t("periodNo", { n: period.periodNo })) : t("somePeriod"),
          };
          return <li key={`${view.entryId}-${view.kind}-${view.teacherId ?? index}`}>{t(`detail.${view.kind}`, params)}</li>;
        })}
      </ul>
    </div>
  );
}
