"use client";

import { useQuery } from "@tanstack/react-query";
import { BanIcon, ChevronLeftIcon, ChevronRightIcon, DoorOpenIcon, MapPinIcon, RepeatIcon, UserRoundIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { dayColumns, isChanged, periodLabel, teacherNames, timeLabel, zoneDiffers, changedCount } from "@/lib/timetable/lessons";
import { TIMETABLE_GC_MS, type Lesson, type Week } from "@/lib/timetable/queries";
import { shiftWeek, weekdayName, weekWindow } from "@/lib/timetable/week";
import { cn } from "@/lib/utils";
import { Notice } from "@/components/ui/notice";

/** One lesson: what the API sent for the date (after the day's override), in the lesson's own zone. */
export function LessonCard({
  lesson,
  showClass,
  displayZone,
  action,
}: {
  lesson: Lesson;
  showClass: boolean;
  displayZone?: string;
  action?: React.ReactNode;
}) {
  const t = useTranslations("school.timetable.week");
  const locale = useLocale();
  const label = periodLabel(lesson.periodLabels, locale) ?? t("period", { n: lesson.periodNo });
  const teachers = teacherNames(lesson);
  const cancelled = lesson.status === "CANCELLED";
  return (
    <li
      className={cn("flex flex-col gap-1.5 rounded-lg border bg-card p-3 text-sm", isChanged(lesson) && "border-primary/40")}
      data-testid="lesson"
      data-status={lesson.status}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="font-semibold tabular-nums">
          <span dir="ltr">{timeLabel(lesson)}</span>
          {zoneDiffers(lesson.timeZone, displayZone) ? <span className="ms-2 text-xs font-normal text-muted-foreground">{lesson.timeZone}</span> : null}
        </p>
        <span className="text-xs text-muted-foreground">{label}</span>
      </div>
      <p className={cn("text-base font-bold", cancelled && "text-muted-foreground line-through")}>{lesson.subjectName ?? t("unknownSubject")}</p>
      {showClass && lesson.className ? <p className="text-muted-foreground">{lesson.className}</p> : null}
      {lesson.status !== "CANCELLED" ? (
        <>
          {lesson.roomName ? (
            <p className="flex items-center gap-1.5 text-muted-foreground">
              <MapPinIcon className="size-4 shrink-0" aria-hidden />
              <span className="sr-only">{t("room")}</span>
              {lesson.roomName}
            </p>
          ) : null}
          {teachers.length > 0 ? (
            <p className="flex items-center gap-1.5 text-muted-foreground">
              <UserRoundIcon className="size-4 shrink-0" aria-hidden />
              <span className="sr-only">{lesson.status === "SUBSTITUTED" ? t("substitute") : t("teachers")}</span>
              {teachers.join(", ")}
            </p>
          ) : null}
        </>
      ) : null}
      {isChanged(lesson) ? (
        <Badge variant="outline" className="self-start border-primary/50 text-brand" data-testid="lesson-status">
          {lesson.status === "CANCELLED" ? <BanIcon aria-hidden /> : lesson.status === "SUBSTITUTED" ? <RepeatIcon aria-hidden /> : <DoorOpenIcon aria-hidden />}
          {t(`status.${lesson.status}`)}
        </Badge>
      ) : null}
      {action}
    </li>
  );
}

/** A week's lessons, one section per school day (weekend days only when they hold a lesson). */
export function WeekDays({
  from,
  to,
  lessons,
  today,
  showClass,
  displayZone,
  renderAction,
}: {
  from: string;
  to: string;
  lessons: readonly Lesson[];
  today?: string;
  showClass: boolean;
  displayZone?: string;
  renderAction?: (lesson: Lesson) => React.ReactNode;
}) {
  const t = useTranslations("school.timetable.week");
  const locale = useLocale();
  const format = useFormatDate();
  const days = dayColumns(from, to, lessons);
  return (
    <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-5" data-testid="week-days">
      {days.map((day) => (
        <section key={day.date} aria-labelledby={`day-${day.date}`} className="flex min-w-0 flex-col gap-2">
          <h3 id={`day-${day.date}`} className="flex flex-wrap items-center gap-2 text-sm font-bold" aria-current={day.date === today ? "date" : undefined}>
            <span>{weekdayName(day.weekday, locale)}</span>
            <span className="font-normal text-muted-foreground">{format(day.date)}</span>
            {day.date === today ? <Badge>{t("today")}</Badge> : null}
          </h3>
          {day.lessons.length === 0 ? (
            <p className="rounded-lg border border-dashed p-3 text-sm text-muted-foreground">{t("noLessonsDay")}</p>
          ) : (
            <ul className="flex flex-col gap-2">
              {day.lessons.map((lesson) => (
                <LessonCard key={lesson.id} lesson={lesson} showClass={showClass} displayZone={displayZone} action={renderAction?.(lesson)} />
              ))}
            </ul>
          )}
        </section>
      ))}
    </div>
  );
}

/** Previous week, this week, next week, and the dates shown. */
export function WeekNav({ anchor, today, onChange }: { anchor: string; today: string; onChange: (anchor: string) => void }) {
  const t = useTranslations("school.timetable.week");
  const format = useFormatDate();
  const { from, to } = weekWindow(anchor);
  return (
    <div className="flex flex-wrap items-center gap-2" role="group" aria-label={t("navLabel")}>
      <Button variant="outline" size="icon" aria-label={t("previous")} onClick={() => onChange(shiftWeek(anchor, -1))}>
        <ChevronLeftIcon className="size-5 rtl:rotate-180" aria-hidden />
      </Button>
      <Button variant="outline" onClick={() => onChange(today)} disabled={weekWindow(today).from === from}>
        {t("thisWeek")}
      </Button>
      <Button variant="outline" size="icon" aria-label={t("next")} onClick={() => onChange(shiftWeek(anchor, 1))}>
        <ChevronRightIcon className="size-5 rtl:rotate-180" aria-hidden />
      </Button>
      <p className="ms-1 font-semibold" aria-live="polite">
        {t("range", { from: format(from), to: format(to) })}
      </p>
    </div>
  );
}

/**
 * Navigation, loading and the week itself for any of the week reads. `load` takes the Monday and the Sunday of the shown week;
 * `queryKey` must name every input of the read. Whatever the API answers is shown as it is.
 */
export function WeekPanel({
  initialDate,
  today,
  displayZone,
  queryKey,
  load,
  enabled = true,
  showClass,
  emptyText,
  renderAction,
  header,
}: {
  initialDate: string;
  today: string;
  displayZone?: string;
  queryKey: (from: string, to: string) => readonly unknown[];
  load: (from: string, to: string) => Promise<Week>;
  enabled?: boolean;
  showClass: boolean;
  emptyText: string;
  renderAction?: (lesson: Lesson) => React.ReactNode;
  header?: React.ReactNode;
}) {
  const t = useTranslations("school.timetable.week");
  const [anchor, setAnchor] = useState(initialDate);
  const { from, to } = weekWindow(anchor);
  const week = useQuery({ queryKey: queryKey(from, to), queryFn: () => load(from, to), enabled, gcTime: TIMETABLE_GC_MS });
  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        {header}
        <WeekNav anchor={anchor} today={today} onChange={setAnchor} />
      </div>
      {!enabled ? null : week.isPending ? (
        <LoadingRows rows={3} />
      ) : week.isError ? (
        <ErrorNotice message={errorMessage(week.error, t("loadFailed"))} onRetry={() => void week.refetch()} />
      ) : (
        <>
          {week.data.truncated ? (
            <Notice tone="neutral" role="status">
              {t("truncated")}
            </Notice>
          ) : null}
          {week.data.lessons.length === 0 ? (
            <EmptyNotice>{emptyText}</EmptyNotice>
          ) : (
            <>
              {changedCount(week.data.lessons) > 0 ? (
                <p role="status" className="text-sm font-medium text-brand">
                  {t("changes", { count: changedCount(week.data.lessons) })}
                </p>
              ) : null}
              <WeekDays
                from={from}
                to={to}
                lessons={week.data.lessons}
                today={today}
                showClass={showClass}
                displayZone={displayZone ?? week.data.timeZone}
                renderAction={renderAction}
              />
            </>
          )}
        </>
      )}
    </div>
  );
}
