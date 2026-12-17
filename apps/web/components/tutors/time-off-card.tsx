"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { PlusIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { useDisplayPlace } from "@/components/display-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { addTimeOff, deleteTimeOff, fetchMyTimeOff, tgk } from "@/lib/tutoring/queries";
import { EMPTY_TIME_OFF, timeOffBody, timeOffProblem, type TimeOffDraft } from "@/lib/tutoring/service-form";
import { dayIn } from "@/lib/tutoring/week";
import { TUTOR_GC_MS } from "@/lib/tutors/queries";
import { clockTime } from "@/lib/tutor-directory/view";
import type { TutorProfile } from "@/lib/tutors/types";
import { InlineProblem, useTutorMutation } from "./shared";

/**
 * Time off: days (or one day's hours) the tutor is not available, next to the weekly pattern. Families see no slot on them.
 * The dates are the tutor's own days in their time zone; no reason is stored. The list is the tutor's, in memory only.
 */
export function TimeOffCard({ profile, today: todayOverride }: { profile: TutorProfile; today?: string }) {
  const t = useTranslations("tutorServices.timeOff");
  const tutors = useTranslations("tutors");
  const formatDate = useFormatDate();
  const place = useDisplayPlace();
  const queryClient = useQueryClient();
  const list = useQuery({ queryKey: tgk.timeOff, queryFn: fetchMyTimeOff, gcTime: TUTOR_GC_MS, retry: false });
  const [draft, setDraft] = useState<TimeOffDraft>(EMPTY_TIME_OFF);
  const [submitted, setSubmitted] = useState(false);
  // "Today" is a date in the tutor's zone: the zone of their weekly pattern, else their place's.
  const zone = (profile.availability ?? []).find((slot) => slot.timeZone)?.timeZone ?? place?.timeZone;
  const [openedAt] = useState(() => Date.now());
  const today = todayOverride ?? (zone ? dayIn(openedAt, zone) : "");
  const problem = submitted ? timeOffProblem(draft, today) : null;
  const set = (patch: Partial<TimeOffDraft>) => setDraft((current) => ({ ...current, ...patch }));
  const add = useTutorMutation(
    async (body: ReturnType<typeof timeOffBody>, key) => addTimeOff(body, key),
    async () => {
      setDraft(EMPTY_TIME_OFF);
      setSubmitted(false);
      await queryClient.invalidateQueries({ queryKey: tgk.timeOff });
    },
  );
  const remove = useMutation({
    gcTime: 0,
    mutationFn: (id: string) => deleteTimeOff(id),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: tgk.timeOff }),
  });
  const items = list.data?.items ?? [];

  return (
    <Card data-testid="tutor-time-off">
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {list.isError ? <InlineProblem error={list.error} fallback={t("loadFailed")} /> : null}
        {list.data && items.length === 0 ? <p className="text-sm text-muted-foreground">{t("empty")}</p> : null}
        {items.length > 0 ? (
          <ul className="flex flex-col gap-2" data-testid="time-off-list">
            {items.map((item) => {
              const range = item.startsOn === item.endsOn ? formatDate(item.startsOn ?? "") : t("range", { from: formatDate(item.startsOn ?? ""), to: formatDate(item.endsOn ?? "") });
              const window = item.startTime && item.endTime ? ` · ${clockTime(item.startTime)} – ${clockTime(item.endTime)}` : "";
              return (
                <li key={item.id} className="flex items-center justify-between gap-2 rounded-2xl border px-3 py-1">
                  <span>
                    {range}
                    {window}
                    {item.timeZone ? <span className="text-sm text-muted-foreground"> ({item.timeZone})</span> : null}
                  </span>
                  <Button type="button" variant="ghost" size="icon" className="size-11" disabled={remove.isPending} aria-label={t("remove", { range: `${range}${window}` })} onClick={() => remove.mutate(item.id ?? "")}>
                    <XIcon className="size-4" aria-hidden />
                  </Button>
                </li>
              );
            })}
          </ul>
        ) : null}
        {remove.isError ? <InlineProblem error={remove.error} fallback={tutors("saveFailed")} /> : null}

        <form
          noValidate
          autoComplete="off"
          className="flex flex-col gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            setSubmitted(true);
            if (!timeOffProblem(draft, today)) add.mutate(timeOffBody(draft));
          }}
        >
          <div className="grid gap-3 sm:grid-cols-2">
            <FormField label={t("from")} {...(draft.startsOn ? { hint: formatDate(draft.startsOn) } : {})}>{(props) => <Input {...props} type="date" min={today || undefined} value={draft.startsOn} onChange={(e) => set({ startsOn: e.target.value, ...(draft.endsOn === "" || draft.endsOn < e.target.value ? { endsOn: e.target.value } : {}) })} />}</FormField>
            <FormField label={t("to")} {...(draft.endsOn ? { hint: formatDate(draft.endsOn) } : {})} error={problem && problem !== "windowBoth" && problem !== "windowOneDay" && problem !== "windowOrder" ? t(`problem.${problem}`) : null}>
              {(props) => <Input {...props} type="date" min={draft.startsOn || today || undefined} value={draft.endsOn} onChange={(e) => set({ endsOn: e.target.value })} />}
            </FormField>
            <FormField label={t("startTime")} hint={t("windowHint")}>
              {(props) => <Input {...props} type="time" value={draft.startTime} onChange={(e) => set({ startTime: e.target.value })} />}
            </FormField>
            <FormField label={t("endTime")} error={problem === "windowBoth" || problem === "windowOneDay" || problem === "windowOrder" ? t(`problem.${problem}`) : null}>
              {(props) => <Input {...props} type="time" value={draft.endTime} onChange={(e) => set({ endTime: e.target.value })} />}
            </FormField>
          </div>
          {add.isError ? <InlineProblem error={add.error} fallback={tutors("saveFailed")} /> : null}
          <div>
            <Button type="submit" variant="outline" className="min-h-11" disabled={add.isPending}>
              <PlusIcon className="size-4" aria-hidden />
              {t("add")}
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}
