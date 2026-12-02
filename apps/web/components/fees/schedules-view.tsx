"use client";

import { CalendarSyncIcon, CirclePlayIcon, PauseIcon, PencilIcon, PlusIcon, SquareIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { fieldErrors } from "@/lib/console/errors";
import { canManageFees } from "@/lib/fees/access";
import { buildSchedule, buildScheduleUpdate, DAY_OF_MONTH, type ScheduleForm, type FormError } from "@/lib/fees/forms";
import { BILLING_CYCLES, fetchSchedules, fk, type BillingCycle, type Schedule } from "@/lib/fees/queries";
import { scheduleActions, type ScheduleAction } from "@/lib/fees/view";
import { ListBody, ToneBadge, useFeeList, useProblemMessage } from "./fees-ui";
import { useStructureOptions } from "./lookups";

type Confirmable = "activate" | "end";

/**
 * Billing schedules: the rule that bills a structure's items of one cycle by itself. A schedule is created as a draft and
 * becomes live only when a second person activates it (the API decides who counts as the second person and says so).
 */
export function SchedulesView() {
  const t = useTranslations("school.fees.schedules");
  const { school, permissions } = useSchool();
  const manage = canManageFees(permissions);
  const format = useFormatDate();
  const structures = useStructureOptions();
  const [editing, setEditing] = useState<Schedule | "new" | null>(null);
  const [confirm, setConfirm] = useState<{ schedule: Schedule; action: Confirmable } | null>(null);
  const list = useFeeList(fk.schedules(school.id), (cursor) => fetchSchedules(school.id, {}, cursor));
  const structureName = (id: string) => structures.data?.items.find((s) => s.id === id)?.name ?? "";
  const quick = useSubmit({
    mutationFn: async ({ schedule, action }: { schedule: Schedule; action: "pause" | "resume" }) =>
      unwrap(
        action === "pause"
          ? await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/schedules/{scheduleId}/pause", {
              params: { path: { schoolId: school.id, scheduleId: schedule.id } },
            })
          : await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/schedules/{scheduleId}/resume", {
              params: { path: { schoolId: school.id, scheduleId: schedule.id } },
            }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
  });
  const add = manage ? (
    <Button onClick={() => setEditing("new")}>
      <PlusIcon className="size-4" aria-hidden />
      {t("add")}
    </Button>
  ) : null;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
        {add}
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={CalendarSyncIcon} emptyAction={add}>
        {(rows: Schedule[]) => (
          <ul className="flex flex-col gap-3">
            {rows.map((schedule) => (
              <li key={schedule.id}>
                <Card className="shadow-none">
                  <CardContent className="flex flex-col gap-3">
                    <div className="flex flex-wrap items-start justify-between gap-3">
                      <div className="min-w-0">
                        <h2 className="text-lg font-bold">{structureName(schedule.feeStructureId) || t("structureUnknown")}</h2>
                        <p className="text-sm text-muted-foreground">
                          {t(`cycles.${schedule.cycle}`)}
                          {schedule.cycle === "MONTHLY" ? ` · ${t("onDay", { day: schedule.dayOfMonth })}` : ""}
                          {` · ${t("dueAfter", { days: schedule.dueAfterDays })}`}
                        </p>
                      </div>
                      <ToneBadge tone={schedule.status === "ACTIVE" ? "good" : schedule.status === "PAUSED" ? "warn" : "neutral"}>{t(`status.${schedule.status}`)}</ToneBadge>
                    </div>
                    <dl className="grid gap-x-6 gap-y-1 text-sm sm:grid-cols-3">
                      <div>
                        <dt className="text-muted-foreground">{t("startsOn")}</dt>
                        <dd className="font-semibold">{format(schedule.startsOn)}</dd>
                      </div>
                      <div>
                        <dt className="text-muted-foreground">{t("endsOn")}</dt>
                        <dd className="font-semibold">{schedule.endsOn ? format(schedule.endsOn) : t("openEnded")}</dd>
                      </div>
                      <div>
                        <dt className="text-muted-foreground">{t("nextRun")}</dt>
                        <dd className="font-semibold">{schedule.nextRunOn && schedule.status === "ACTIVE" ? format(schedule.nextRunOn) : "–"}</dd>
                      </div>
                    </dl>
                    {schedule.activationMode && schedule.activationMode !== "SECOND_PERSON" ? (
                      <p className="text-sm text-muted-foreground">{t("approvedByOne")}</p>
                    ) : null}
                    {manage ? (
                      <div className="flex flex-wrap gap-2">
                        {scheduleActions(schedule.status).map((action) => (
                          <ScheduleButton
                            key={action}
                            action={action}
                            disabled={quick.isPending}
                            onEdit={() => setEditing(schedule)}
                            onConfirm={(a) => setConfirm({ schedule, action: a })}
                            onQuick={(a) => quick.mutate({ schedule, action: a })}
                          />
                        ))}
                      </div>
                    ) : null}
                  </CardContent>
                </Card>
              </li>
            ))}
          </ul>
        )}
      </ListBody>
      {editing !== null ? <ScheduleDialog schedule={editing === "new" ? null : editing} onClose={() => setEditing(null)} /> : null}
      {confirm ? <TransitionDialog schedule={confirm.schedule} action={confirm.action} name={structureName(confirm.schedule.feeStructureId)} onClose={() => setConfirm(null)} /> : null}
    </div>
  );
}

function ScheduleButton({
  action,
  disabled,
  onEdit,
  onConfirm,
  onQuick,
}: {
  action: ScheduleAction;
  disabled: boolean;
  onEdit: () => void;
  onConfirm: (action: "activate" | "end") => void;
  onQuick: (action: "pause" | "resume") => void;
}) {
  const t = useTranslations("school.fees.schedules");
  switch (action) {
    case "edit":
      return (
        <Button size="sm" variant="outline" onClick={onEdit}>
          <PencilIcon className="size-4" aria-hidden />
          {t("edit")}
        </Button>
      );
    case "activate":
      return (
        <Button size="sm" onClick={() => onConfirm("activate")}>
          <CirclePlayIcon className="size-4" aria-hidden />
          {t("activate")}
        </Button>
      );
    case "pause":
    case "resume":
      return (
        <Button size="sm" variant="outline" disabled={disabled} onClick={() => onQuick(action)}>
          {action === "pause" ? <PauseIcon className="size-4" aria-hidden /> : <CirclePlayIcon className="size-4" aria-hidden />}
          {t(action)}
        </Button>
      );
    case "end":
      return (
        <Button size="sm" variant="outline" onClick={() => onConfirm("end")}>
          <SquareIcon className="size-4" aria-hidden />
          {t("end")}
        </Button>
      );
  }
}

function TransitionDialog({ schedule, action, name, onClose }: { schedule: Schedule; action: "activate" | "end"; name: string; onClose: () => void }) {
  const t = useTranslations("school.fees.schedules");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const run = useSubmit({
    mutationFn: async () =>
      unwrap(
        action === "activate"
          ? await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/schedules/{scheduleId}/activate", {
              params: { path: { schoolId: school.id, scheduleId: schedule.id } },
            })
          : await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/schedules/{scheduleId}/end", {
              params: { path: { schoolId: school.id, scheduleId: schedule.id } },
            }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t(`${action}Done`),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      title={t(`${action}Title`, { name })}
      description={t(`${action}Body`)}
      confirmLabel={t(action)}
      destructive={action === "end"}
      pending={run.isPending}
      error={run.isError ? problem(run.error, t("saveFailed")) : null}
      onConfirm={() => run.mutate()}
      onClose={onClose}
    />
  );
}

function ScheduleDialog({ schedule, onClose }: { schedule: Schedule | null; onClose: () => void }) {
  const t = useTranslations("school.fees.schedules");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const structures = useStructureOptions("ACTIVE");
  const [form, setForm] = useState<ScheduleForm>({
    feeStructureId: schedule?.feeStructureId ?? "",
    cycle: schedule?.cycle ?? "MONTHLY",
    dayOfMonth: schedule ? String(schedule.dayOfMonth) : "1",
    dueAfterDays: schedule ? String(schedule.dueAfterDays) : "14",
    startsOn: schedule?.startsOn ?? "",
    endsOn: schedule?.endsOn ?? "",
  });
  const [errors, setErrors] = useState<Record<string, FormError>>({});

  const save = useSubmit({
    mutationFn: async (_: void, idempotencyKey) => {
      const api = getBrowserApi();
      if (schedule) {
        const built = buildScheduleUpdate(form);
        if (!built.ok) throw new Error("invalid");
        return unwrap(
          await api.PATCH("/api/v1/schools/{schoolId}/fees/schedules/{scheduleId}", {
            params: { path: { schoolId: school.id, scheduleId: schedule.id } },
            body: built.body,
          }),
        );
      }
      const built = buildSchedule(form);
      if (!built.ok) throw new Error("invalid");
      return unwrap(
        await api.POST("/api/v1/schools/{schoolId}/fees/schedules", {
          params: { path: { schoolId: school.id } },
          headers: { "Idempotency-Key": idempotencyKey },
          body: built.body,
        }),
      );
    },
    invalidate: [fk.all(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const server = fieldErrors(save.error);
  const message = (field: string) => (errors[field] ? tv(errors[field]) : (server[field] ?? null));

  function submit() {
    const built = buildSchedule(form);
    if (!built.ok) {
      setErrors(built.errors);
      return;
    }
    setErrors({});
    save.mutate();
  }

  return (
    <FormDialog
      icon={CalendarSyncIcon}
      title={schedule ? t("editTitle") : t("add")}
      description={schedule ? undefined : t("addHint")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? problem(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      {schedule ? null : (
        <>
          <SelectField
            label={t("fields.structure")}
            value={form.feeStructureId}
            onChange={(value) => setForm({ ...form, feeStructureId: value })}
            placeholder={t("fields.pick")}
            error={message("feeStructureId")}
            options={(structures.data?.items ?? []).map((s) => ({ value: s.id, label: s.name }))}
          />
          <SelectField
            label={t("fields.cycle")}
            hint={t("fields.cycleHint")}
            value={form.cycle}
            onChange={(value) => setForm({ ...form, cycle: value as BillingCycle })}
            options={BILLING_CYCLES.map((c) => ({ value: c, label: t(`cycles.${c}`) }))}
          />
        </>
      )}
      {form.cycle === "MONTHLY" ? (
        <FormField label={t("fields.dayOfMonth", { min: DAY_OF_MONTH.min, max: DAY_OF_MONTH.max })} error={message("dayOfMonth")}>
          {(props) => <Input {...props} inputMode="numeric" value={form.dayOfMonth} onChange={(e) => setForm({ ...form, dayOfMonth: e.target.value })} />}
        </FormField>
      ) : null}
      <FormField label={t("fields.dueAfterDays")} hint={t("fields.dueAfterDaysHint")} error={message("dueAfterDays")}>
        {(props) => <Input {...props} inputMode="numeric" value={form.dueAfterDays} onChange={(e) => setForm({ ...form, dueAfterDays: e.target.value })} />}
      </FormField>
      <div className="grid gap-4 sm:grid-cols-2">
        <FormField label={t("fields.startsOn")} error={message("startsOn")}>
          {(props) => <Input {...props} type="date" value={form.startsOn} onChange={(e) => setForm({ ...form, startsOn: e.target.value })} />}
        </FormField>
        <FormField label={t("fields.endsOn")} hint={t("fields.endsOnHint")} error={message("endsOn")}>
          {(props) => <Input {...props} type="date" value={form.endsOn} onChange={(e) => setForm({ ...form, endsOn: e.target.value })} />}
        </FormField>
      </div>
    </FormDialog>
  );
}
