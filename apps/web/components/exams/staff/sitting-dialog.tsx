"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CalendarClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { exk } from "@/lib/exams/staff/keys";
import { emptySitting, RESULTS_RELEASES, sittingProblems, sittingRequest, sittingState, type SittingProblem, type SittingState } from "@/lib/exams/staff/sitting-form";
import { scheduleSitting, updateSitting } from "@/lib/exams/staff/sitting-queries";
import type { ResultsRelease, Sitting } from "@/lib/exams/staff/types";
import { gk } from "@/lib/grading/queries";
import { qzk } from "@/lib/quizzes/keys";
import { useKeyTracker } from "./use-banks";

/** Schedules a draft quiz as an online exam, or replaces the schedule before it opens. */
export function SittingDialog({
  schoolId,
  classId,
  quizId,
  timeZone,
  sitting,
  onClose,
}: {
  schoolId: string;
  classId: string;
  quizId: string;
  /** The zone the times are picked and shown in (the school's). */
  timeZone: string;
  sitting?: Sitting;
  onClose: () => void;
}) {
  const t = useTranslations("school.exams.schedule");
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const zone = sitting?.timeZone ?? timeZone;
  const [state, setState] = useState<SittingState>(() => (sitting ? sittingState(sitting) : emptySitting()));
  const [problems, setProblems] = useState<SittingProblem[]>([]);
  const [error, setError] = useState<string | null>(null);
  const set = (patch: Partial<SittingState>) => setState((previous) => ({ ...previous, ...patch }));

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const body = sittingRequest(state, zone);
      return sitting ? updateSitting(schoolId, classId, quizId, body) : scheduleSitting(schoolId, classId, quizId, body, keys.keyFor(body));
    },
    onSuccess: async () => {
      keys.done();
      toast.success(t("saved"));
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: exk.sittingAll(schoolId, quizId) }),
        queryClient.invalidateQueries({ queryKey: qzk.classAll(schoolId, classId) }),
        queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) }),
      ]);
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });
  const problem = (...which: SittingProblem[]) => {
    const found = problems.find((p) => which.includes(p));
    return found ? t(`problems.${found}`) : null;
  };

  return (
    <FormDialog
      icon={CalendarClockIcon}
      title={t(sitting ? "editTitle" : "title")}
      description={sitting ? t("zoneNote", { zone }) : t("help")}
      submitLabel={t(sitting ? "save" : "submit")}
      pending={save.isPending}
      error={error}
      onClose={onClose}
      className="sm:max-w-2xl"
      onSubmit={() => {
        setError(null);
        const found = sittingProblems(state, zone);
        setProblems(found);
        if (found.length === 0) save.mutate();
      }}
    >
      {sitting ? null : <p className="text-sm text-muted-foreground">{t("zoneNote", { zone })}</p>}
      <div className="grid gap-3 sm:grid-cols-2">
        <FormField label={t("opens")} error={problem("opensRequired")}>
          {(props) => <Input {...props} type="datetime-local" value={state.opensAt} onChange={(e) => set({ opensAt: e.target.value })} />}
        </FormField>
        <FormField label={t("closes")} error={problem("closesRequired", "windowOrder", "windowTooLong")}>
          {(props) => <Input {...props} type="datetime-local" value={state.closesAt} onChange={(e) => set({ closesAt: e.target.value })} />}
        </FormField>
        <FormField label={t("duration")} hint={t("durationHint")} error={problem("durationInvalid")}>
          {(props) => <Input {...props} inputMode="numeric" value={state.duration} onChange={(e) => set({ duration: e.target.value })} />}
        </FormField>
        <FormField label={t("perPage")} error={problem("perPageInvalid")}>
          {(props) => <Input {...props} inputMode="numeric" value={state.perPage} onChange={(e) => set({ perPage: e.target.value })} />}
        </FormField>
      </div>
      <SelectField
        label={t("release")}
        value={state.resultsRelease}
        onChange={(value) => set({ resultsRelease: value as ResultsRelease })}
        options={RESULTS_RELEASES.map((value) => ({ value, label: t(`releaseOption.${value}`) }))}
        hint={t("releaseHint")}
      />
      <CheckboxField label={t("singleDevice")} hint={t("singleDeviceHint")} checked={state.singleDevice} onChange={(singleDevice) => set({ singleDevice })} />
      <CheckboxField label={t("shuffleQuestions")} checked={state.shuffleQuestions} onChange={(shuffleQuestions) => set({ shuffleQuestions })} />
      <CheckboxField label={t("shuffleOptions")} checked={state.shuffleOptions} onChange={(shuffleOptions) => set({ shuffleOptions })} />
      <details className="flex flex-col gap-3 rounded-xl bg-muted p-3">
        <summary className="min-h-6 cursor-pointer text-sm font-semibold">{t("advanced")}</summary>
        <div className="mt-3 flex flex-col gap-3">
          <FormField label={t("grace")} hint={t("graceHint")} error={problem("graceInvalid")}>
            {(props) => <Input {...props} inputMode="numeric" className="max-w-32" value={state.grace} onChange={(e) => set({ grace: e.target.value })} />}
          </FormField>
          <FormField label={t("networks")} hint={t("networksHint")} error={problem("networksTooMany", "networkTooLong")}>
            {(props) => <Textarea {...props} rows={3} dir="ltr" autoComplete="off" spellCheck={false} value={state.networks} onChange={(e) => set({ networks: e.target.value })} />}
          </FormField>
        </div>
      </details>
    </FormDialog>
  );
}
