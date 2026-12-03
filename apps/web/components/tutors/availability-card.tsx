"use client";

import { useQuery } from "@tanstack/react-query";
import { PlusIcon, XIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { findCountry } from "@school/validation/country";
import { FormField } from "@/components/console/form-field";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { metaQuery } from "@/lib/meta-query";
import { REFERENCE_STALE_MS } from "@/lib/tutor-directory/queries";
import { DAYS } from "@/lib/tutor-directory/types";
import { dayName } from "@/lib/tutor-directory/view";
import { replaceAvailability } from "@/lib/tutors/queries";
import { TEACHING_LIMITS, slotProblems, slotsBody, slotsDraft, type SlotDraft } from "@/lib/tutors/teaching";
import type { TutorProfile } from "@/lib/tutors/types";
import { InlineProblem, SavedNote, useApplyProfile, useTutorMutation } from "./shared";

/** The weekly pattern: windows in an explicit time zone. It is informational: nothing is booked. */
export function AvailabilityCard({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutors.teaching.availability");
  const tutors = useTranslations("tutors");
  const locale = useLocale();
  const apply = useApplyProfile();
  const meta = useQuery({ ...metaQuery, staleTime: REFERENCE_STALE_MS });
  const saved = slotsDraft(profile.availability);
  const [list, setList] = useState(saved);
  // Keys of windows that are not saved yet.
  const [added, setAdded] = useState(0);
  // The zone of the windows already saved, else the default zone of the tutor's country (from the API, D42).
  const zone = saved[0]?.timeZone ?? findCountry(meta.data?.countries ?? [], profile.countryCode)?.defaultTimezone;
  const problems = slotProblems(list);
  const changed = JSON.stringify(slotsBody(list)) !== JSON.stringify(slotsBody(saved));
  const save = useTutorMutation(async () => replaceAvailability(slotsBody(list)), async (next) => {
    await apply(next);
    setList(slotsDraft(next.availability));
  });
  const set = (key: string, patch: Partial<SlotDraft>) => setList(list.map((slot) => (slot.key === key ? { ...slot, ...patch } : slot)));
  const zones = [...new Set(list.map((slot) => slot.timeZone ?? zone).filter(Boolean))];

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {zones.length === 1 ? <p className="text-sm font-medium">{t("zone", { zone: zones[0]! })}</p> : null}
        {list.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("empty")}</p>
        ) : (
          <ul className="flex flex-col gap-3" data-testid="tutor-slots">
            {list.map((slot, index) => (
              <li key={slot.key} className="flex flex-col gap-2 rounded-2xl border p-3">
                <div className="flex flex-wrap items-start gap-3">
                  <FormField label={t("day")} className="min-w-40 flex-1">
                    {(props) => (
                      <Select value={String(slot.day)} onValueChange={(value) => set(slot.key, { day: Number(value) })}>
                        <SelectTrigger {...props} className="w-full">
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {DAYS.map((day) => (
                            <SelectItem key={day} value={String(day)}>
                              {dayName(day, locale)}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    )}
                  </FormField>
                  <FormField label={t("from")} error={problems[slot.key] ? t(`problem.${problems[slot.key]!}`) : null}>
                    {(props) => <Input {...props} type="time" value={slot.start} onChange={(e) => set(slot.key, { start: e.target.value })} />}
                  </FormField>
                  <FormField label={t("to")}>
                    {(props) => <Input {...props} type="time" value={slot.end} onChange={(e) => set(slot.key, { end: e.target.value })} />}
                  </FormField>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon"
                    className="mt-[1.625rem]"
                    aria-label={t("remove", { number: index + 1 })}
                    onClick={() => setList(list.filter((s) => s.key !== slot.key))}
                  >
                    <XIcon className="size-4" aria-hidden />
                  </Button>
                </div>
                {zones.length > 1 ? <p className="text-sm text-muted-foreground">{t("zone", { zone: slot.timeZone ?? zone ?? "" })}</p> : null}
                <label className="flex min-h-11 items-center gap-3 text-sm font-medium">
                  <input type="checkbox" className="size-5 accent-primary" checked={slot.active} onChange={(e) => set(slot.key, { active: e.target.checked })} />
                  {t("active")}
                </label>
              </li>
            ))}
          </ul>
        )}
        <div>
          <Button
            type="button"
            variant="outline"
            // Not before the zone is known: a window is always sent with an explicit zone.
            disabled={!zone || list.length >= TEACHING_LIMITS.slots}
            onClick={() => {
              setAdded(added + 1);
              setList([...list, { key: `new-${added}`, day: 1, start: "", end: "", timeZone: zone, active: true }]);
            }}
          >
            <PlusIcon className="size-4" aria-hidden />
            {t("add")}
          </Button>
        </div>
        {save.isError ? <InlineProblem error={save.error} fallback={tutors("saveFailed")} /> : null}
        <div className="flex flex-wrap items-center gap-3">
          <Button type="button" disabled={!changed || Object.keys(problems).length > 0 || save.isPending} onClick={() => save.mutate()}>
            {t("save")}
          </Button>
          <SavedNote show={save.isSuccess && !changed} />
        </div>
      </CardContent>
    </Card>
  );
}
