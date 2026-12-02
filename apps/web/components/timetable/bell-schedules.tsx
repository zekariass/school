"use client";

import { useQuery } from "@tanstack/react-query";
import { ClockIcon, LockIcon, PencilIcon, PlusIcon, StarIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { LocalizedInputs } from "@/components/school/localized-fields";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import {
  emptyPeriodForm,
  isClean,
  LABEL_MAX,
  NAME_MAX,
  PERIOD_KINDS,
  periodFormOf,
  periodRequest,
  periodUpdate,
  validateName,
  validatePeriod,
  type PeriodForm,
} from "@/lib/timetable/forms";
import { hhmm, periodLabel } from "@/lib/timetable/lessons";
import { sortedPeriods } from "@/lib/timetable/grid";
import {
  addPeriod,
  createSchedule,
  deletePeriod,
  fetchSchedules,
  TIMETABLE_GC_MS,
  tk,
  updatePeriod,
  updateSchedule,
  type BellPeriod,
  type BellSchedule,
} from "@/lib/timetable/queries";

/** The school's bell schedules and their periods: when each lesson period starts and ends. */
export function BellSchedules() {
  const t = useTranslations("school.timetable.bell");
  const { school } = useSchool();
  const locale = useLocale();
  const schedules = useQuery({ queryKey: tk.schedules(school.id), queryFn: () => fetchSchedules(school.id), gcTime: TIMETABLE_GC_MS });
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<BellSchedule | null>(null);
  const [period, setPeriod] = useState<{ schedule: BellSchedule; period: BellPeriod | null } | null>(null);
  const [removing, setRemoving] = useState<{ schedule: BellSchedule; period: BellPeriod } | null>(null);

  const remove = useSubmit({
    mutationFn: async (target: { schedule: BellSchedule; period: BellPeriod }) => deletePeriod(school.id, target.schedule.id, target.period.id),
    invalidate: [tk.schedules(school.id)],
    successMessage: t("periodDeleted"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setRemoving(null),
  });

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-muted-foreground">{t("intro")}</p>
        <Button onClick={() => setCreating(true)}>
          <PlusIcon className="size-4" aria-hidden />
          {t("add")}
        </Button>
      </div>
      {schedules.isPending ? (
        <LoadingRows rows={2} />
      ) : schedules.isError ? (
        <ErrorNotice message={errorMessage(schedules.error, t("loadFailed"))} onRetry={() => void schedules.refetch()} />
      ) : schedules.data.length === 0 ? (
        <EmptyNotice icon={ClockIcon} action={<Button onClick={() => setCreating(true)}>{t("add")}</Button>}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-3">
          {schedules.data.map((schedule) => (
            <li key={schedule.id}>
              <Card className="shadow-none">
                <CardContent className="flex flex-col gap-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex min-w-0 flex-wrap items-center gap-2">
                      <h3 className="min-w-0 truncate text-lg font-bold">{schedule.name}</h3>
                      {schedule.defaultSchedule ? (
                        <Badge>
                          <StarIcon aria-hidden />
                          {t("default")}
                        </Badge>
                      ) : null}
                      {schedule.status === "ARCHIVED" ? <Badge variant="outline">{t("archived")}</Badge> : null}
                      {schedule.frozen ? (
                        <Badge variant="outline">
                          <LockIcon aria-hidden />
                          {t("frozen")}
                        </Badge>
                      ) : null}
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                      <Button size="sm" variant="outline" onClick={() => setPeriod({ schedule, period: null })} disabled={schedule.frozen}>
                        <PlusIcon className="size-4" aria-hidden />
                        {t("addPeriod")}
                      </Button>
                      <Button size="icon-sm" variant="ghost" aria-label={t("editSchedule", { name: schedule.name })} onClick={() => setEditing(schedule)}>
                        <PencilIcon className="size-4" aria-hidden />
                      </Button>
                    </div>
                  </div>
                  {schedule.frozen ? <p className="text-sm text-muted-foreground">{t("frozenHint")}</p> : null}
                  {schedule.periods.length === 0 ? (
                    <p className="text-sm text-muted-foreground">{t("noPeriods")}</p>
                  ) : (
                    <div className="overflow-x-auto">
                      <table className="w-full text-start text-sm">
                        <caption className="sr-only">{t("periodsOf", { name: schedule.name })}</caption>
                        <thead>
                          <tr className="text-muted-foreground">
                            <th scope="col" className="py-2 pe-3 text-start font-semibold">{t("number")}</th>
                            <th scope="col" className="py-2 pe-3 text-start font-semibold">{t("kindLabel")}</th>
                            <th scope="col" className="py-2 pe-3 text-start font-semibold">{t("time")}</th>
                            <th scope="col" className="py-2 pe-3 text-start font-semibold">{t("name")}</th>
                            <th scope="col" className="py-2 text-end font-semibold">
                              <span className="sr-only">{t("actions")}</span>
                            </th>
                          </tr>
                        </thead>
                        <tbody>
                          {sortedPeriods(schedule.periods).map((p) => (
                            <tr key={p.id} className="border-t">
                              <td className="py-2 pe-3 tabular-nums">{p.periodNo}</td>
                              <td className="py-2 pe-3">{t(`kinds.${p.kind}`)}</td>
                              <td className="py-2 pe-3 tabular-nums" dir="ltr">{hhmm(p.startsAt)}–{hhmm(p.endsAt)}</td>
                              <td className="py-2 pe-3">{periodLabel(p.labels, locale) ?? "–"}</td>
                              <td className="py-2 text-end">
                                <Button
                                  size="icon-sm"
                                  variant="ghost"
                                  aria-label={t("editPeriod", { n: p.periodNo })}
                                  disabled={schedule.frozen}
                                  onClick={() => setPeriod({ schedule, period: p })}
                                >
                                  <PencilIcon className="size-4" aria-hidden />
                                </Button>
                                <Button
                                  size="icon-sm"
                                  variant="ghost"
                                  aria-label={t("deletePeriod", { n: p.periodNo })}
                                  disabled={schedule.frozen}
                                  onClick={() => setRemoving({ schedule, period: p })}
                                >
                                  <Trash2Icon className="size-4" aria-hidden />
                                </Button>
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                </CardContent>
              </Card>
            </li>
          ))}
        </ul>
      )}
      {creating ? <ScheduleDialog schedule={null} onClose={() => setCreating(false)} /> : null}
      {editing ? <ScheduleDialog schedule={editing} onClose={() => setEditing(null)} /> : null}
      {period ? <PeriodDialog schedule={period.schedule} period={period.period} onClose={() => setPeriod(null)} /> : null}
      {removing ? (
        <ConfirmDialog
          title={t("deletePeriodTitle", { n: removing.period.periodNo })}
          description={t("deletePeriodBody")}
          confirmLabel={t("deletePeriodConfirm")}
          pending={remove.isPending}
          error={remove.isError ? errorMessage(remove.error, t("saveFailed")) : null}
          onConfirm={() => remove.mutate(removing)}
          onClose={() => setRemoving(null)}
        />
      ) : null}
    </div>
  );
}

function ScheduleDialog({ schedule, onClose }: { schedule: BellSchedule | null; onClose: () => void }) {
  const t = useTranslations("school.timetable.bell");
  const tv = useTranslations("school.timetable.validation");
  const { school } = useSchool();
  const [name, setName] = useState(schedule?.name ?? "");
  const [makeDefault, setMakeDefault] = useState(false);
  const [status, setStatus] = useState<BellSchedule["status"]>(schedule?.status ?? "ACTIVE");
  const [shown, setShown] = useState(false);
  const save = useSubmit({
    mutationFn: async (_: void, key) =>
      schedule
        ? updateSchedule(school.id, schedule.id, { name: name.trim(), status, ...(makeDefault ? { makeDefault: true } : {}) })
        : createSchedule(school.id, { name: name.trim(), ...(makeDefault ? { makeDefault: true } : {}) }, key),
    invalidate: [tk.schedules(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const problem = validateName(name);
  const server = fieldErrors(save.error);
  return (
    <FormDialog
      title={schedule ? t("editTitle") : t("createTitle")}
      icon={ClockIcon}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={() => {
        setShown(true);
        if (!problem) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("scheduleName")} error={shown && problem ? tv(problem) : (server.name ?? null)}>
        {(props) => <Input {...props} value={name} maxLength={NAME_MAX} onChange={(e) => setName(e.target.value)} />}
      </FormField>
      {schedule ? (
        <SelectField
          label={t("status")}
          value={status}
          onChange={(v) => setStatus(v as BellSchedule["status"])}
          options={[
            { value: "ACTIVE", label: t("statusActive") },
            { value: "ARCHIVED", label: t("statusArchived") },
          ]}
        />
      ) : null}
      {!schedule?.defaultSchedule ? <CheckboxField label={t("makeDefault")} checked={makeDefault} onChange={setMakeDefault} hint={t("makeDefaultHint")} /> : null}
    </FormDialog>
  );
}

function PeriodDialog({ schedule, period, onClose }: { schedule: BellSchedule; period: BellPeriod | null; onClose: () => void }) {
  const t = useTranslations("school.timetable.bell");
  const tv = useTranslations("school.timetable.validation");
  const { school } = useSchool();
  const [form, setForm] = useState<PeriodForm>(() => (period ? periodFormOf(period) : emptyPeriodForm(schedule.periods)));
  const [shown, setShown] = useState(false);
  const set = (patch: Partial<PeriodForm>) => setForm((f) => ({ ...f, ...patch }));
  const save = useSubmit({
    mutationFn: async () =>
      period ? updatePeriod(school.id, schedule.id, period.id, periodUpdate(form)) : addPeriod(school.id, schedule.id, periodRequest(form)),
    invalidate: [tk.schedules(school.id)],
    successMessage: t("periodSaved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const problems = validatePeriod(form, schedule.periods, period?.id);
  const server = fieldErrors(save.error);
  const msg = (key: keyof typeof problems) => (shown && problems[key] ? tv(problems[key]) : (server[key] ?? null));
  return (
    <FormDialog
      title={period ? t("editPeriodTitle", { n: period.periodNo }) : t("addPeriodTitle", { name: schedule.name })}
      icon={ClockIcon}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={() => {
        setShown(true);
        if (isClean(problems)) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("number")} error={msg("periodNo")}>
        {(props) => <Input {...props} type="number" inputMode="numeric" min={1} max={20} value={form.periodNo} onChange={(e) => set({ periodNo: e.target.value })} />}
      </FormField>
      <SelectField
        label={t("kindLabel")}
        value={form.kind}
        onChange={(v) => set({ kind: v as PeriodForm["kind"] })}
        options={PERIOD_KINDS.map((k) => ({ value: k, label: t(`kinds.${k}`) }))}
        hint={t("kindHint")}
      />
      <div className="grid gap-4 sm:grid-cols-2">
        <FormField label={t("starts")} error={msg("startsAt")}>
          {(props) => <Input {...props} type="time" value={form.startsAt} onChange={(e) => set({ startsAt: e.target.value })} />}
        </FormField>
        <FormField label={t("ends")} error={msg("endsAt")}>
          {(props) => <Input {...props} type="time" value={form.endsAt} onChange={(e) => set({ endsAt: e.target.value })} />}
        </FormField>
      </div>
      <LocalizedInputs
        languages={school.country.languageCodes}
        values={form.labels}
        onChange={(labels) => set({ labels })}
        label={(language) => t("periodName", { language })}
        maxLength={LABEL_MAX}
        hint={t("periodNameHint")}
      />
    </FormDialog>
  );
}
