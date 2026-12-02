"use client";

import { useQuery } from "@tanstack/react-query";
import { PlusIcon, RepeatIcon, Undo2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { canChangeOn } from "@/lib/timetable/lessons";
import type { Lookups, NameIndex } from "@/lib/timetable/lookups";
import { deleteOverride, fetchOverrides, TIMETABLE_GC_MS, tk, type Override } from "@/lib/timetable/queries";
import { addDays, weekdayName, isoWeekday } from "@/lib/timetable/week";
import { OverrideDialog } from "./override-dialog";

/** How far ahead the list of changes looks. */
export const OVERRIDES_AHEAD_DAYS = 30;

/** The changes made to single lessons (a substitute, a cancelled lesson, another room) from today on, and the way to add or take back one. */
export function OverridesView({ lookups, names, today }: { lookups: Lookups; names: NameIndex; today: string }) {
  const t = useTranslations("school.timetable.overrides");
  const locale = useLocale();
  const format = useFormatDate();
  const { school } = useSchool();
  const to = addDays(today, OVERRIDES_AHEAD_DAYS);
  const overrides = useQuery({ queryKey: tk.overrides(school.id, today, to), queryFn: () => fetchOverrides(school.id, today, to), gcTime: TIMETABLE_GC_MS });
  const [creating, setCreating] = useState(false);
  const [removing, setRemoving] = useState<Override | null>(null);
  const remove = useSubmit({
    mutationFn: async (o: Override) => deleteOverride(school.id, o.id),
    invalidate: [tk.allOverrides(school.id), tk.views(school.id)],
    successMessage: t("takenBack"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setRemoving(null),
  });

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-muted-foreground">{t("intro", { days: OVERRIDES_AHEAD_DAYS })}</p>
        <Button onClick={() => setCreating(true)}>
          <PlusIcon className="size-4" aria-hidden />
          {t("add")}
        </Button>
      </div>
      {overrides.isPending ? (
        <LoadingRows rows={3} />
      ) : overrides.isError ? (
        <ErrorNotice message={errorMessage(overrides.error, t("loadFailed"))} onRetry={() => void overrides.refetch()} />
      ) : overrides.data.length === 0 ? (
        <EmptyNotice icon={RepeatIcon} action={<Button onClick={() => setCreating(true)}>{t("add")}</Button>}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-2">
          {overrides.data.map((o) => (
            <li key={o.id} className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border bg-card p-3" data-testid="override">
              <div className="min-w-0">
                <p className="flex flex-wrap items-center gap-2 font-bold">
                  <span>
                    {weekdayName(isoWeekday(o.onDate), locale, "short")} {format(o.onDate)}
                  </span>
                  <Badge variant="outline">{t(`types.${o.type}`)}</Badge>
                </p>
                <p className="text-sm text-muted-foreground">
                  {[names.className(o.classId), names.subjectName(o.subjectId)].filter(Boolean).join(" · ")}
                  {o.type === "SUBSTITUTE" && o.substituteTeacherId ? ` · ${t("by", { name: names.teacherName(o.substituteTeacherId) ?? t("someTeacher") })}` : ""}
                  {o.type === "ROOM_CHANGE" && o.roomId ? ` · ${t("in", { name: names.roomName(o.roomId) ?? t("someRoom") })}` : ""}
                  {o.reasonCode ? ` · ${t(`reasons.${o.reasonCode}`)}` : ""}
                </p>
              </div>
              {canChangeOn(o.onDate, today) ? (
                <Button size="sm" variant="outline" onClick={() => setRemoving(o)}>
                  <Undo2Icon className="size-4" aria-hidden />
                  {t("takeBack")}
                </Button>
              ) : null}
            </li>
          ))}
        </ul>
      )}
      {creating ? <OverrideDialog lookups={lookups} today={today} onClose={() => setCreating(false)} /> : null}
      {removing ? (
        <ConfirmDialog
          title={t("takeBackTitle")}
          description={t("takeBackBody")}
          confirmLabel={t("takeBackConfirm")}
          destructive={false}
          pending={remove.isPending}
          error={remove.isError ? errorMessage(remove.error, t("saveFailed")) : null}
          onConfirm={() => remove.mutate(removing)}
          onClose={() => setRemoving(null)}
        />
      ) : null}
    </div>
  );
}
