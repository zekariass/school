"use client";

import { useQuery } from "@tanstack/react-query";
import { RepeatIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { FormDialog } from "@/components/school/form-dialog";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Input } from "@/components/ui/input";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import { timeLabel } from "@/lib/timetable/lessons";
import type { Lookups } from "@/lib/timetable/lookups";
import { createOverride, fetchClassWeek, TIMETABLE_GC_MS, tk, type Lesson } from "@/lib/timetable/queries";
import {
  OVERRIDE_REASONS,
  OVERRIDE_TYPES,
  overrideRequest,
  validateOverride,
  type OverrideForm,
} from "@/lib/timetable/forms";
import { isIsoDate } from "@/lib/timetable/week";

/** A lesson the dialog opens on: "change this lesson on this date". */
export interface OverridePreset {
  classId: string;
  entryId: string;
  date: string;
}

/**
 * One lesson on one date: a substitute teacher, a cancellation or another room. The API checks everything again (the date,
 * the weekday, who is free) and answers with its own words, which are shown here. The reason code stays in the school's
 * records: families are told only that a lesson changed.
 */
export function OverrideDialog({
  lookups,
  today,
  preset,
  onClose,
}: {
  lookups: Lookups;
  today: string;
  preset?: OverridePreset;
  onClose: () => void;
}) {
  const t = useTranslations("school.timetable.overrides");
  const tv = useTranslations("school.timetable.validation");
  const { school } = useSchool();
  const [classId, setClassId] = useState(preset?.classId ?? "");
  const [form, setForm] = useState<OverrideForm>({
    entryId: preset?.entryId ?? "",
    onDate: preset?.date ?? today,
    type: "SUBSTITUTE",
    substituteTeacherId: "",
    roomId: "",
    reasonCode: "",
  });
  const [shown, setShown] = useState(false);
  const set = (patch: Partial<OverrideForm>) => setForm((f) => ({ ...f, ...patch }));

  // The lessons the class has on that date (the API's own week, after any earlier override).
  const week = useQuery({
    queryKey: tk.classWeek(school.id, classId, form.onDate),
    queryFn: () => fetchClassWeek(school.id, classId, form.onDate),
    enabled: classId !== "" && isIsoDate(form.onDate),
    gcTime: TIMETABLE_GC_MS,
  });
  const lessons: Lesson[] = (week.data?.lessons ?? []).filter((l) => l.date === form.onDate);
  const chosen = lessons.find((l) => l.entryId === form.entryId);

  const save = useSubmit({
    mutationFn: (_: void, key) => createOverride(school.id, overrideRequest(form), key),
    invalidate: [tk.views(school.id), tk.allOverrides(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const problems = validateOverride(form, today);
  const server = fieldErrors(save.error);
  const shownProblem = (key: keyof typeof problems) => (shown && problems[key] ? tv(problems[key]) : (server[key] ?? null));

  function submit() {
    setShown(true);
    if (Object.values(problems).some((p) => p !== null)) return;
    save.mutate();
  }

  const lessonOptions = lessons.map((l) => ({
    value: l.entryId,
    label: `${timeLabel(l)} · ${l.subjectName ?? ""}${l.status === "CANCELLED" ? ` (${t("alreadyCancelled")})` : ""}`,
  }));
  const ownTeachers = new Set(chosen?.teachers.map((x) => x.teacherId) ?? []);

  return (
    <FormDialog
      title={t("dialogTitle")}
      description={t("dialogHint")}
      icon={RepeatIcon}
      submitLabel={t("save")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <SelectField
        label={t("class")}
        value={classId}
        onChange={(v) => {
          setClassId(v);
          set({ entryId: "" });
        }}
        options={lookups.classes.map((c) => ({ value: c.id, label: c.name }))}
        placeholder={t("choose")}
        disabled={!!preset}
      />
      <FormField label={t("date")} error={shownProblem("onDate")}>
        {(props) => (
          <Input
            {...props}
            type="date"
            value={form.onDate}
            min={today}
            disabled={!!preset}
            onChange={(e) => set({ onDate: e.target.value, entryId: preset ? form.entryId : "" })}
          />
        )}
      </FormField>
      <SelectField
        label={t("lesson")}
        value={form.entryId}
        onChange={(v) => set({ entryId: v })}
        options={lessonOptions}
        placeholder={week.isPending && classId !== "" ? t("loadingLessons") : lessons.length === 0 && classId !== "" ? t("noLessons") : t("choose")}
        error={shownProblem("entryId")}
        disabled={!!preset || classId === ""}
      />
      <SelectField
        label={t("type")}
        value={form.type}
        onChange={(v) => set({ type: v as OverrideForm["type"] })}
        options={OVERRIDE_TYPES.map((type) => ({ value: type, label: t(`types.${type}`) }))}
      />
      {form.type === "SUBSTITUTE" ? (
        <SelectField
          label={t("substitute")}
          value={form.substituteTeacherId}
          onChange={(v) => set({ substituteTeacherId: v })}
          options={lookups.teachers.filter((x) => !ownTeachers.has(x.id)).map((x) => ({ value: x.id, label: x.name }))}
          placeholder={t("choose")}
          error={shownProblem("substituteTeacherId")}
        />
      ) : null}
      {form.type === "ROOM_CHANGE" ? (
        <SelectField
          label={t("room")}
          value={form.roomId}
          onChange={(v) => set({ roomId: v })}
          options={lookups.rooms.filter((r) => r.active).map((r) => ({ value: r.id, label: r.name }))}
          placeholder={t("choose")}
          error={shownProblem("roomId")}
        />
      ) : null}
      <SelectField
        label={t("reason")}
        value={form.reasonCode}
        onChange={(v) => set({ reasonCode: v as OverrideForm["reasonCode"] })}
        options={OVERRIDE_REASONS.map((r) => ({ value: r, label: t(`reasons.${r}`) }))}
        noneLabel={t("noReason")}
        hint={t("reasonHint")}
      />
    </FormDialog>
  );
}
