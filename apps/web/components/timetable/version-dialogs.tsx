"use client";

import { CalendarCheckIcon, CopyIcon, PencilIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Input } from "@/components/ui/input";
import { useFormatDate } from "@/components/calendar-preference";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import { earliestEffective, NAME_MAX, validateEffectiveFrom, validateName } from "@/lib/timetable/forms";
import type { AcademicYear } from "@/lib/school/queries";
import { Notice } from "@/components/ui/notice";
import {
  copyVersion,
  createVersion,
  deleteVersion,
  publishVersion,
  renameVersion,
  tk,
  type BellSchedule,
  type Version,
} from "@/lib/timetable/queries";

/** A new empty DRAFT for an academic year and the bell schedule it will use (the schedule cannot change later). */
export function NewVersionDialog({
  years,
  schedules,
  onCreated,
  onClose,
}: {
  years: readonly AcademicYear[];
  schedules: readonly BellSchedule[];
  onCreated: (version: Version) => void;
  onClose: () => void;
}) {
  const t = useTranslations("school.timetable.versions");
  const tv = useTranslations("school.timetable.validation");
  const { school } = useSchool();
  const usable = schedules.filter((s) => s.status === "ACTIVE" && s.periods.length > 0);
  const [name, setName] = useState("");
  const [yearId, setYearId] = useState(years.find((y) => y.current)?.id ?? years[0]?.id ?? "");
  const [scheduleId, setScheduleId] = useState(usable.find((s) => s.defaultSchedule)?.id ?? usable[0]?.id ?? "");
  const [shown, setShown] = useState(false);
  const save = useSubmit({
    mutationFn: (_: void, key) => createVersion(school.id, { name: name.trim(), academicYearId: yearId, bellScheduleId: scheduleId }, key),
    invalidate: [tk.versions(school.id)],
    successMessage: t("created"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: (version) => onCreated(version),
  });
  const nameProblem = validateName(name);
  const server = fieldErrors(save.error);
  return (
    <FormDialog
      title={t("newTitle")}
      description={t("newHint")}
      icon={PlusIcon}
      submitLabel={t("create")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={() => {
        setShown(true);
        if (!nameProblem && yearId && scheduleId) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("name")} error={shown && nameProblem ? tv(nameProblem) : (server.name ?? null)}>
        {(props) => <Input {...props} value={name} maxLength={NAME_MAX} onChange={(e) => setName(e.target.value)} />}
      </FormField>
      <SelectField
        label={t("year")}
        value={yearId}
        onChange={setYearId}
        options={years.map((y) => ({ value: y.id, label: y.name }))}
        error={shown && !yearId ? tv("required") : null}
      />
      <SelectField
        label={t("schedule")}
        value={scheduleId}
        onChange={setScheduleId}
        options={usable.map((s) => ({ value: s.id, label: s.name }))}
        hint={usable.length === 0 ? t("noSchedule") : t("scheduleHint")}
        error={shown && !scheduleId ? tv("required") : null}
      />
    </FormDialog>
  );
}

/** Copies a version of any status, lessons and teachers included, into a new DRAFT: the way to change a published timetable. */
export function CopyVersionDialog({ version, onCopied, onClose }: { version: Version; onCopied: (copy: Version) => void; onClose: () => void }) {
  const t = useTranslations("school.timetable.versions");
  const { school } = useSchool();
  const [name, setName] = useState(version.name);
  const save = useSubmit({
    mutationFn: (_: void, key) => copyVersion(school.id, version.id, name.trim() || undefined, key),
    invalidate: [tk.versions(school.id)],
    successMessage: t("copied"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: (copy) => onCopied(copy),
  });
  return (
    <FormDialog
      title={t("copyTitle", { name: version.name })}
      description={t("copyHint")}
      icon={CopyIcon}
      submitLabel={t("copy")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={() => save.mutate()}
      onClose={onClose}
    >
      <FormField label={t("name")}>{(props) => <Input {...props} value={name} maxLength={NAME_MAX} onChange={(e) => setName(e.target.value)} />}</FormField>
    </FormDialog>
  );
}

export function RenameVersionDialog({ version, onClose }: { version: Version; onClose: () => void }) {
  const t = useTranslations("school.timetable.versions");
  const tv = useTranslations("school.timetable.validation");
  const { school } = useSchool();
  const [name, setName] = useState(version.name);
  const [shown, setShown] = useState(false);
  const save = useSubmit({
    mutationFn: async () => renameVersion(school.id, version.id, name.trim()),
    invalidate: [tk.versions(school.id), tk.version(school.id, version.id)],
    successMessage: t("renamed"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const problem = validateName(name);
  return (
    <FormDialog
      title={t("renameTitle")}
      icon={PencilIcon}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={() => {
        setShown(true);
        if (!problem) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("name")} error={shown && problem ? tv(problem) : null}>
        {(props) => <Input {...props} value={name} maxLength={NAME_MAX} onChange={(e) => setName(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

export function DeleteVersionDialog({ version, onDeleted, onClose }: { version: Version; onDeleted: () => void; onClose: () => void }) {
  const t = useTranslations("school.timetable.versions");
  const { school } = useSchool();
  const remove = useSubmit({
    mutationFn: async () => deleteVersion(school.id, version.id),
    invalidate: [tk.versions(school.id)],
    successMessage: t("deleted"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onDeleted,
  });
  return (
    <ConfirmDialog
      title={t("deleteTitle", { name: version.name })}
      description={t("deleteBody", { count: version.entryCount })}
      confirmLabel={t("deleteConfirm")}
      pending={remove.isPending}
      error={remove.isError ? errorMessage(remove.error, t("saveFailed")) : null}
      onConfirm={() => remove.mutate()}
      onClose={onClose}
    />
  );
}

/**
 * Publishes a DRAFT from a date in the school's zone: today or later, inside the academic year. The version it replaces ends the
 * day before and the teachers of the new one are told (the API does both). `incomplete` is the number of classes whose coverage
 * is not complete: a warning, not a block (the API decides what may be published).
 */
export function PublishDialog({
  version,
  year,
  today,
  timeZone,
  incomplete,
  onClose,
}: {
  version: Version;
  year?: AcademicYear;
  today: string;
  /** The zone the API's capabilities named: the date is a date in it. */
  timeZone: string;
  incomplete: number | null;
  onClose: () => void;
}) {
  const t = useTranslations("school.timetable.publish");
  const tv = useTranslations("school.timetable.validation");
  const { school } = useSchool();
  const format = useFormatDate();
  const earliest = earliestEffective(today, year);
  const [date, setDate] = useState(earliest);
  const [shown, setShown] = useState(false);
  const save = useSubmit({
    mutationFn: async () => publishVersion(school.id, version.id, date),
    invalidate: [tk.all(school.id)],
    successMessage: t("published"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const problem = validateEffectiveFrom(date, today, year);
  const server = fieldErrors(save.error);
  return (
    <FormDialog
      title={t("title", { name: version.name })}
      description={t("hint")}
      icon={CalendarCheckIcon}
      submitLabel={t("confirm")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={() => {
        setShown(true);
        if (!problem) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("effectiveFrom")} hint={t("zoneNote", { zone: timeZone })} error={shown && problem ? tv(problem) : (server.effectiveFrom ?? null)}>
        {(props) => <Input {...props} type="date" value={date} min={earliest} max={year?.endsOn} onChange={(e) => setDate(e.target.value)} />}
      </FormField>
      {year ? <p className="text-sm text-muted-foreground">{t("year", { name: year.name, from: format(year.startsOn), to: format(year.endsOn) })}</p> : null}
      {incomplete !== null && incomplete > 0 ? (
        <Notice tone="neutral" role="status">
          {t("incomplete", { count: incomplete })}
        </Notice>
      ) : null}
      <p className="text-sm text-muted-foreground">{t("immutable")}</p>
    </FormDialog>
  );
}
