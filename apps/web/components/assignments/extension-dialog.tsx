"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CalendarClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { EXTENSION_REASONS, extensionBody, extensionForm, extensionOf, extensionProblems, type ExtensionForm, type ExtensionProblem, type ExtensionTarget } from "@/lib/assignments/extension";
import { ak, ASSIGNMENTS_GC_MS, putExtension } from "@/lib/assignments/queries";
import type { Assignment, Extension, ExtensionReason } from "@/lib/assignments/types";
import { fetchRoster, sk } from "@/lib/school/queries";
import { useExtensions, useGroups } from "./use-assignments";

/** The students (individual work) or groups (group work) of an assignment by id, for the extension screens. */
export function useExtensionTargets(schoolId: string, assignment: Assignment): { pending: boolean; targets: { id: string; label: string; target: ExtensionTarget }[] } {
  const group = !!assignment.groupWork;
  const groups = useGroups(schoolId, assignment.id, group);
  const roster = useQuery({
    queryKey: sk.classRoster(schoolId, assignment.classId),
    queryFn: () => fetchRoster(schoolId, assignment.classId),
    enabled: !group,
    staleTime: 60_000,
    gcTime: ASSIGNMENTS_GC_MS,
  });
  if (group) {
    return { pending: groups.isPending, targets: (groups.data ?? []).map((g) => ({ id: g.id, label: g.name, target: { groupId: g.id } })) };
  }
  const addressed = (roster.data ?? []).filter((s) => assignment.assignedToAll || assignment.targetStudentIds?.includes(s.studentId));
  return { pending: roster.isPending, targets: addressed.map((s) => ({ id: s.studentId, label: s.displayName, target: { studentId: s.studentId } })) };
}

/**
 * A new deadline for one student or one group: the date (and optionally the last day for late work) on the school's clock and
 * a reason from a fixed list. `initial` opens it for that student or group; without it the teacher picks one. Names and the
 * reason stay in memory; the API decides whether the date is allowed and its sentence is shown.
 */
export function ExtensionDialog({ schoolId, timeZone, assignment, initial, onClose }: { schoolId: string; timeZone: string; assignment: Assignment; initial?: ExtensionTarget; onClose: () => void }) {
  const t = useTranslations("school.assignments.extensions");
  const { query, items } = useExtensions(schoolId, assignment.id, true);
  const targets = useExtensionTargets(schoolId, assignment);
  const [picked, setPicked] = useState(initial ? ("studentId" in initial ? initial.studentId : initial.groupId) : "");
  const chosen = targets.targets.find((x) => x.id === picked);
  const existing = chosen ? extensionOf(items, chosen.target) : undefined;

  if (query.isPending || targets.pending) {
    return (
      <FormDialog title={t("dialogTitle")} icon={CalendarClockIcon} pending onSubmit={() => undefined} onClose={onClose}>
        <LoadingRows rows={2} />
      </FormDialog>
    );
  }
  return (
    <ExtensionFields
      // A different target starts from that target's own extension.
      key={`${picked}:${existing?.id ?? "new"}`}
      schoolId={schoolId}
      timeZone={timeZone}
      assignment={assignment}
      existing={existing}
      target={chosen?.target}
      picker={
        initial ? (
          <p className="font-medium" data-testid="extension-target">
            {chosen?.label}
          </p>
        ) : (
          <SelectField
            label={assignment.groupWork ? t("group") : t("student")}
            value={picked}
            onChange={setPicked}
            placeholder={t("choose")}
            options={targets.targets.map((x) => ({ value: x.id, label: x.label }))}
          />
        )
      }
      onClose={onClose}
    />
  );
}

function ExtensionFields({
  schoolId,
  timeZone,
  assignment,
  existing,
  target,
  picker,
  onClose,
}: {
  schoolId: string;
  timeZone: string;
  assignment: Assignment;
  existing: Extension | undefined;
  target: ExtensionTarget | undefined;
  picker: React.ReactNode;
  onClose: () => void;
}) {
  const t = useTranslations("school.assignments.extensions");
  const format = useFormatInstant(timeZone);
  const queryClient = useQueryClient();
  const allowLate = assignment.allowLate ?? true;
  const [form, setForm] = useState<ExtensionForm>(() => extensionForm(existing, timeZone));
  const [tried, setTried] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const problems = extensionProblems(form, timeZone, allowLate);
  const problem = (p: ExtensionProblem) => (tried && problems.includes(p) ? t(`problems.${p}`) : null);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => putExtension(schoolId, assignment.id, extensionBody(form, target!, timeZone, allowLate)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ak.all });
      toast.success(t("saved"));
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  function submit() {
    setError(null);
    setTried(true);
    if (!target) {
      setError(t("problems.targetRequired"));
      return;
    }
    if (problems.length === 0) save.mutate();
  }

  return (
    <FormDialog title={t("dialogTitle")} description={t("dialogHelp")} icon={CalendarClockIcon} pending={save.isPending} error={error} onSubmit={submit} onClose={onClose}>
      <div className="flex flex-col gap-4" data-testid="extension-form">
        {picker}
        {assignment.dueAt ? <p className="text-sm text-muted-foreground">{t("original", { when: format(assignment.dueAt) })}</p> : null}
        <FormField label={t("due")} hint={t("zoneNote", { zone: timeZone })} error={problem("dueRequired")}>
          {(props) => <Input {...props} type="datetime-local" value={form.dueLocal} onChange={(e) => setForm({ ...form, dueLocal: e.target.value })} data-testid="extension-due" />}
        </FormField>
        {allowLate ? (
          <FormField label={t("lateUntil")} hint={t("lateUntilHint")} error={problem("lateUntilInvalid")}>
            {(props) => <Input {...props} type="datetime-local" value={form.lateUntilLocal} onChange={(e) => setForm({ ...form, lateUntilLocal: e.target.value })} data-testid="extension-late-until" />}
          </FormField>
        ) : null}
        <SelectField
          label={t("reason")}
          hint={t("reasonHint")}
          value={form.reason}
          onChange={(reason) => setForm({ ...form, reason: reason as ExtensionReason })}
          placeholder={t("choose")}
          options={EXTENSION_REASONS.map((value) => ({ value, label: t(`reasons.${value}`) }))}
          error={problem("reasonRequired")}
        />
      </div>
    </FormDialog>
  );
}
