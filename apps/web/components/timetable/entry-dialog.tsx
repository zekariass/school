"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { PlusIcon, PresentationIcon, Trash2Icon, XIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { acknowledgementKey, clashesOfError, unavailableOfError } from "@/lib/timetable/clash";
import { canCheck, entryRequest, MAX_TEACHERS, validateTeachers, type EntryForm, type TeacherRow } from "@/lib/timetable/forms";
import { sortedPeriods } from "@/lib/timetable/grid";
import { hhmm, periodLabel } from "@/lib/timetable/lessons";
import { subjectsOfClass, type Lookups, type NameIndex } from "@/lib/timetable/lookups";
import { checkEntry, createEntry, deleteEntry, refreshAfterLessonChange, replaceEntry, tk, type BellPeriod, type Entry, type Version } from "@/lib/timetable/queries";
import { weekdayName } from "@/lib/timetable/week";
import { ClashNotice } from "./clash-notice";
import { UnavailableNotice } from "./unavailable-notice";

/** Where a new lesson starts: the class and the cell that was chosen. */
export interface EntryPreset {
  classId: string;
  weekday: number;
  periodId: string;
}

/**
 * Places a lesson in a DRAFT, or changes, moves or removes one. While the form names a slot and a subject it asks the API
 * what the lesson would clash with (`entries/check`) and shows the answer under the fields; a write that clashes anyway is
 * refused with a 409 and the same list. A teacher the school marked unavailable in that period is a warning with the same two
 * sources (the check's `unavailable`, a 409 `timetable.teacher_unavailable`): the lesson is placed only after the person
 * ticks "place it anyway", which is sent as `acknowledgeUnavailable` and holds for that day, period and set of teachers only.
 */
export function EntryDialog({
  version,
  periods,
  entries,
  lookups,
  names,
  entry,
  preset,
  onClose,
}: {
  version: Version;
  periods: readonly BellPeriod[];
  entries: readonly Entry[];
  lookups: Lookups;
  names: NameIndex;
  /** The lesson to change; absent when placing a new one. */
  entry?: Entry;
  preset?: EntryPreset;
  onClose: () => void;
}) {
  const t = useTranslations("school.timetable.entry");
  const tv = useTranslations("school.timetable.validation");
  const locale = useLocale();
  const { school } = useSchool();
  const [form, setForm] = useState<EntryForm>(() => ({
    classId: entry?.classId ?? preset?.classId ?? "",
    subjectId: entry?.subjectId ?? "",
    weekday: entry?.weekday ?? preset?.weekday ?? 1,
    periodId: entry?.periodId ?? preset?.periodId ?? "",
    roomId: entry?.roomId ?? "",
    teachers: entry?.teachers.length ? entry.teachers.map((x) => ({ teacherId: x.teacherId, role: x.role })) : [{ teacherId: "", role: "LEAD" as const }],
  }));
  const [removing, setRemoving] = useState(false);
  // What the person agreed to place anyway: the day, period and teachers it was given for (a change asks again).
  const [acknowledgedFor, setAcknowledgedFor] = useState<string | null>(null);
  const acknowledged = acknowledgedFor === acknowledgementKey(form);
  const set =(patch: Partial<EntryForm>) => setForm((f) => ({ ...f, ...patch }));

  const cls = lookups.classes.find((c) => c.id === form.classId);
  const subjects = subjectsOfClass(cls, lookups.subjects);
  const lessonPeriods = sortedPeriods(periods).filter((p) => p.kind === "LESSON");
  const teacherProblem = validateTeachers(form.teachers);

  // The API's live answer: what this lesson would clash with (the lesson being changed does not clash with itself).
  const body = { ...entryRequest(form), ...(entry ? { entryId: entry.id } : {}) };
  const check = useQuery({
    queryKey: tk.check(school.id, version.id, body),
    queryFn: () => checkEntry(school.id, version.id, body),
    enabled: canCheck(form),
    gcTime: 0,
    retry: false,
  });

  const queryClient = useQueryClient();
  const changed = async () => {
    await refreshAfterLessonChange(queryClient, school.id, version.id);
    onClose();
  };
  const save = useSubmit({
    mutationFn: (_: void, key) => {
      const request = { ...entryRequest(form), ...(acknowledged ? { acknowledgeUnavailable: true } : {}) };
      return entry ? replaceEntry(school.id, version.id, entry.id, request) : createEntry(school.id, version.id, request, key);
    },
    successMessage: entry ? t("changed") : t("placed"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => void changed(),
  });
  const remove = useSubmit({
    mutationFn: async () => deleteEntry(school.id, version.id, entry!.id),
    successMessage: t("removed"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => void changed(),
  });

  const [shown, setShown] = useState(false);
  const missing = {
    subject: form.subjectId === "",
    period: form.periodId === "",
  };
  function submit() {
    setShown(true);
    if (missing.subject || missing.period || teacherProblem) return;
    save.mutate();
  }

  const setTeacher = (index: number, patch: Partial<TeacherRow>) =>
    set({ teachers: form.teachers.map((row, i) => (i === index ? { ...row, ...patch } : row)) });

  if (removing && entry) {
    return (
      <ConfirmDialog
        title={t("removeTitle")}
        description={t("removeBody", { subject: names.subjectName(entry.subjectId) ?? "", day: weekdayName(entry.weekday, locale) })}
        confirmLabel={t("removeConfirm")}
        pending={remove.isPending}
        error={remove.isError ? errorMessage(remove.error, t("saveFailed")) : null}
        onConfirm={() => remove.mutate()}
        onClose={() => setRemoving(false)}
      />
    );
  }

  const writeClashes = clashesOfError(save.error);
  const checkClashes = check.data && !check.data.ok ? check.data.clashes : [];
  // The API's warning about unavailable teachers: from the live check, else from a refused write (it listed them).
  const writeUnavailable = unavailableOfError(save.error);
  const unavailable = check.data?.unavailable?.length ? check.data.unavailable : writeUnavailable;

  return (
    <FormDialog
      title={entry ? t("changeTitle") : t("placeTitle")}
      description={cls ? t("forClass", { name: cls.name }) : undefined}
      icon={PresentationIcon}
      submitLabel={entry ? t("save") : t("place")}
      pending={save.isPending}
      error={save.isError && writeUnavailable.length === 0 ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
      className="sm:max-w-xl"
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <SelectField
          label={t("weekday")}
          value={String(form.weekday)}
          onChange={(v) => set({ weekday: Number(v) })}
          options={[1, 2, 3, 4, 5, 6, 7].map((d) => ({ value: String(d), label: weekdayName(d, locale) }))}
        />
        <SelectField
          label={t("period")}
          value={form.periodId}
          onChange={(v) => set({ periodId: v })}
          options={lessonPeriods.map((p) => ({
            value: p.id,
            label: `${periodLabel(p.labels, locale) ?? t("periodNo", { n: p.periodNo })} · ${hhmm(p.startsAt)}–${hhmm(p.endsAt)}`,
          }))}
          placeholder={t("choose")}
          error={shown && missing.period ? tv("required") : null}
        />
      </div>
      <SelectField
        label={t("subject")}
        value={form.subjectId}
        onChange={(v) => set({ subjectId: v })}
        options={subjects.map((s) => ({ value: s.id, label: s.name }))}
        placeholder={t("choose")}
        hint={subjects.length === 0 ? t("noSubjects") : undefined}
        error={shown && missing.subject ? tv("required") : null}
      />
      <SelectField
        label={t("room")}
        value={form.roomId}
        onChange={(v) => set({ roomId: v })}
        options={lookups.rooms.filter((r) => r.active || r.id === form.roomId).map((r) => ({ value: r.id, label: r.name }))}
        noneLabel={t("noRoom")}
      />
      <fieldset className="flex flex-col gap-3">
        <legend className="text-sm font-medium">{t("teachers")}</legend>
        {form.teachers.map((row, index) => (
          <div key={index} className="flex flex-wrap items-end gap-2">
            <SelectField
              label={t("teacherN", { n: index + 1 })}
              value={row.teacherId}
              onChange={(v) => setTeacher(index, { teacherId: v })}
              options={lookups.teachers.map((x) => ({ value: x.id, label: x.name }))}
              noneLabel={t("noTeacher")}
              className="min-w-0 flex-1 basis-48"
            />
            <SelectField
              label={t("roleN", { n: index + 1 })}
              value={row.role}
              onChange={(v) => setTeacher(index, { role: v as TeacherRow["role"] })}
              options={[
                { value: "LEAD", label: t("roles.LEAD") },
                { value: "CO", label: t("roles.CO") },
              ]}
              className="w-36"
            />
            {form.teachers.length > 1 ? (
              <Button type="button" size="icon" variant="ghost" aria-label={t("removeTeacher", { n: index + 1 })} onClick={() => set({ teachers: form.teachers.filter((_, i) => i !== index) })}>
                <XIcon className="size-4" aria-hidden />
              </Button>
            ) : null}
          </div>
        ))}
        {form.teachers.length < MAX_TEACHERS ? (
          <Button type="button" variant="outline" size="sm" className="min-h-11 self-start" onClick={() => set({ teachers: [...form.teachers, { teacherId: "", role: "CO" }] })}>
            <PlusIcon className="size-4" aria-hidden />
            {t("addTeacher")}
          </Button>
        ) : null}
        {teacherProblem ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {tv(teacherProblem)}
          </p>
        ) : null}
      </fieldset>

      {writeClashes.length > 0 ? (
        <ClashNotice clashes={writeClashes} entries={entries} periods={periods} names={names} title={t("clashTitle")} />
      ) : checkClashes.length > 0 ? (
        <ClashNotice clashes={checkClashes} entries={entries} periods={periods} names={names} title={t("clashTitle")} />
      ) : check.data?.ok && unavailable.length === 0 ? (
        <p role="status" className="text-sm font-medium text-primary">
          {t("noClash")}
        </p>
      ) : null}
      {writeClashes.length === 0 && checkClashes.length === 0 ? (
        <UnavailableNotice unavailable={unavailable} periods={periods} names={names}>
          <CheckboxField label={t("placeAnyway")} checked={acknowledged} onChange={(on) => setAcknowledgedFor(on ? acknowledgementKey(form) : null)} />
        </UnavailableNotice>
      ) : null}

      {entry ? (
        <Button type="button" variant="outline" className="self-start text-destructive" onClick={() => setRemoving(true)}>
          <Trash2Icon className="size-4" aria-hidden />
          {t("remove")}
        </Button>
      ) : null}
    </FormDialog>
  );
}
