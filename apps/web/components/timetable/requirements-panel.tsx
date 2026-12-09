"use client";

import { useQuery } from "@tanstack/react-query";
import { ListChecksIcon, PencilIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import { ROOM_TYPES, requirementRequest, validateMaxPerDay, validatePerWeek, type RequirementForm } from "@/lib/timetable/forms";
import { subjectsOfClass, type Lookups } from "@/lib/timetable/lookups";
import { deleteRequirement, fetchRequirements, setRequirement, TIMETABLE_GC_MS, tk, type Requirement, type RoomType } from "@/lib/timetable/queries";

/**
 * The weekly periods a class needs for each of its subjects (what the coverage view checks a timetable against). One row
 * per class and subject: saving again replaces it.
 */
export function RequirementsPanel({ lookups }: { lookups: Lookups }) {
  const t = useTranslations("school.timetable.requirements");
  const { school } = useSchool();
  const [classId, setClassId] = useState("");
  const current = classId || lookups.classes[0]?.id || "";
  const cls = lookups.classes.find((c) => c.id === current);
  const subjects = subjectsOfClass(cls, lookups.subjects);
  const rows = useQuery({
    queryKey: tk.requirements(school.id, current),
    queryFn: () => fetchRequirements(school.id, current),
    enabled: current !== "",
    gcTime: TIMETABLE_GC_MS,
  });
  const [editing, setEditing] = useState<{ subjectId: string; existing: Requirement | null } | null>(null);
  const [removing, setRemoving] = useState<Requirement | null>(null);
  const remove = useSubmit({
    mutationFn: async (r: Requirement) => deleteRequirement(school.id, r.id),
    invalidate: [tk.requirements(school.id, current), tk.versions(school.id), tk.allVersionDetails(school.id)],
    successMessage: t("removed"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setRemoving(null),
  });

  if (lookups.classes.length === 0) return <EmptyNotice icon={ListChecksIcon}>{t("noClasses")}</EmptyNotice>;
  const byName = (id: string) => lookups.subjects.find((s) => s.id === id)?.name ?? "";

  return (
    <div className="flex flex-col gap-4">
      <p className="text-muted-foreground">{t("intro")}</p>
      <SelectField label={t("class")} value={current} onChange={setClassId} options={lookups.classes.map((c) => ({ value: c.id, label: c.name }))} className="max-w-sm" />
      {rows.isPending ? (
        <LoadingRows rows={3} />
      ) : rows.isError ? (
        <ErrorNotice message={errorMessage(rows.error, t("loadFailed"))} onRetry={() => void rows.refetch()} />
      ) : subjects.length === 0 ? (
        <EmptyNotice icon={ListChecksIcon}>{t("noSubjects")}</EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-2">
          {subjects.map((subject) => {
            const existing = rows.data.find((r) => r.subjectId === subject.id) ?? null;
            return (
              <li key={subject.id} className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border bg-card p-3">
                <div className="min-w-0">
                  <p className="font-bold">{subject.name}</p>
                  {existing ? (
                    <p className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
                      <span>{t("perWeekValue", { count: existing.periodsPerWeek })}</span>
                      <span>{t("maxPerDayValue", { count: existing.maxPerDay })}</span>
                      {existing.needsDouble ? <Badge variant="outline">{t("double")}</Badge> : null}
                    </p>
                  ) : (
                    <p className="text-sm text-muted-foreground">{t("notSet")}</p>
                  )}
                </div>
                <div className="flex items-center gap-1">
                  <Button size="sm" variant="outline" onClick={() => setEditing({ subjectId: subject.id, existing })}>
                    {existing ? <PencilIcon className="size-4" aria-hidden /> : <PlusIcon className="size-4" aria-hidden />}
                    {existing ? t("change") : t("set")}
                  </Button>
                  {existing ? (
                    <Button size="icon-sm" variant="ghost" aria-label={t("remove", { name: subject.name })} onClick={() => setRemoving(existing)}>
                      <Trash2Icon className="size-4" aria-hidden />
                    </Button>
                  ) : null}
                </div>
              </li>
            );
          })}
        </ul>
      )}
      {editing ? (
        <RequirementDialog classId={current} subjectId={editing.subjectId} subjectName={byName(editing.subjectId)} existing={editing.existing} lookups={lookups} onClose={() => setEditing(null)} />
      ) : null}
      {removing ? (
        <ConfirmDialog
          title={t("removeTitle", { name: byName(removing.subjectId) })}
          description={t("removeBody")}
          confirmLabel={t("removeConfirm")}
          pending={remove.isPending}
          error={remove.isError ? errorMessage(remove.error, t("saveFailed")) : null}
          onConfirm={() => remove.mutate(removing)}
          onClose={() => setRemoving(null)}
        />
      ) : null}
    </div>
  );
}

function RequirementDialog({
  classId,
  subjectId,
  subjectName,
  existing,
  lookups,
  onClose,
}: {
  classId: string;
  subjectId: string;
  subjectName: string;
  existing: Requirement | null;
  lookups: Lookups;
  onClose: () => void;
}) {
  const t = useTranslations("school.timetable.requirements");
  const tv = useTranslations("school.timetable.validation");
  const tr = useTranslations("school.timetable.rooms");
  const { school } = useSchool();
  const [form, setForm] = useState<RequirementForm>({
    periodsPerWeek: existing ? String(existing.periodsPerWeek) : "",
    maxPerDay: existing ? String(existing.maxPerDay) : "2",
    needsDouble: existing?.needsDouble ?? false,
    roomType: existing?.roomType ?? "",
    teacherId: existing?.teacherId ?? "",
  });
  const [shown, setShown] = useState(false);
  const set = (patch: Partial<RequirementForm>) => setForm((f) => ({ ...f, ...patch }));
  const save = useSubmit({
    mutationFn: async () => setRequirement(school.id, requirementRequest(classId, subjectId, form)),
    invalidate: [tk.requirements(school.id, classId), tk.allVersionDetails(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  const perWeek = validatePerWeek(form.periodsPerWeek);
  const maxPerDay = validateMaxPerDay(form.maxPerDay);
  const server = fieldErrors(save.error);
  return (
    <FormDialog
      title={t("dialogTitle", { name: subjectName })}
      icon={ListChecksIcon}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? errorMessage(save.error, t("saveFailed")) : null}
      onSubmit={() => {
        setShown(true);
        if (!perWeek && !maxPerDay) save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("perWeek")} error={shown && perWeek ? tv(perWeek) : (server.periodsPerWeek ?? null)}>
        {(props) => <Input {...props} type="number" inputMode="numeric" min={1} max={20} value={form.periodsPerWeek} onChange={(e) => set({ periodsPerWeek: e.target.value })} />}
      </FormField>
      <FormField label={t("maxPerDay")} error={shown && maxPerDay ? tv(maxPerDay) : (server.maxPerDay ?? null)}>
        {(props) => <Input {...props} type="number" inputMode="numeric" min={1} max={8} value={form.maxPerDay} onChange={(e) => set({ maxPerDay: e.target.value })} />}
      </FormField>
      <CheckboxField label={t("needsDouble")} checked={form.needsDouble} onChange={(needsDouble) => set({ needsDouble })} hint={t("needsDoubleHint")} />
      <SelectField
        label={t("roomType")}
        value={form.roomType}
        onChange={(v) => set({ roomType: v as RoomType | "" })}
        options={ROOM_TYPES.map((r) => ({ value: r, label: tr(`types.${r}`) }))}
        noneLabel={t("anyRoom")}
      />
      <SelectField
        label={t("teacher")}
        value={form.teacherId}
        onChange={(v) => set({ teacherId: v })}
        options={lookups.teachers.map((x) => ({ value: x.id, label: x.name }))}
        noneLabel={t("anyTeacher")}
        hint={t("teacherHint")}
      />
    </FormDialog>
  );
}
