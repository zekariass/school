"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ClipboardCheckIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { gk } from "@/lib/grading/queries";
import { qzk } from "@/lib/quizzes/keys";
import { createQuiz, updateQuiz } from "@/lib/quizzes/staff/queries";
import {
  ANSWER_RELEASES,
  createBody,
  emptySettings,
  hasChanges,
  MAX_INSTRUCTIONS,
  MAX_TITLE,
  SCORING_POLICIES,
  settingsFrom,
  settingsProblems,
  updateBody,
  type QuizSettingsState,
  type SettingsProblem,
} from "@/lib/quizzes/staff/settings-form";
import type { AnswersRelease, QuizDetail, ScoringPolicy } from "@/lib/quizzes/staff/types";
import type { AcademicPeriod, Subject } from "@/lib/school/queries";

/**
 * A new quiz, or the settings of one that is still a draft. Times are picked in the school's time zone, never the browser's.
 * A retry of the same new quiz carries the same `Idempotency-Key`; an update sends only what changed.
 */
export function QuizSettingsDialog({
  schoolId,
  classId,
  quiz,
  timeZone,
  subjects,
  periods,
  defaultSubjectId = "",
  defaultPeriodId = "",
  onClose,
  onCreated,
}: {
  schoolId: string;
  classId: string;
  /** Absent for a new quiz. */
  quiz?: QuizDetail;
  timeZone: string;
  subjects: readonly Subject[];
  periods: readonly AcademicPeriod[];
  defaultSubjectId?: string;
  defaultPeriodId?: string;
  onClose: () => void;
  onCreated?: (quizId: string) => void;
}) {
  const t = useTranslations("school.quizzes.settings");
  const queryClient = useQueryClient();
  const zone = quiz?.timeZone ?? timeZone;
  const [state, setState] = useState<QuizSettingsState>(() => (quiz ? settingsFrom(quiz) : emptySettings(defaultSubjectId, defaultPeriodId)));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const problems = settingsProblems(state, zone);
  const set = (patch: Partial<QuizSettingsState>) => setState((prev) => ({ ...prev, ...patch }));
  const problem = (...which: SettingsProblem[]) => {
    const found = showProblems ? problems.find((p) => which.includes(p)) : undefined;
    return found ? t(`problems.${found}`) : null;
  };

  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (!quiz) {
        const body = createBody(state, zone);
        const fingerprint = JSON.stringify(body);
        if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
        return (await createQuiz(schoolId, classId, body, key.current.key)).id;
      }
      const body = updateBody(state, quiz);
      if (hasChanges(body)) await updateQuiz(schoolId, classId, quiz.id, body);
      return quiz.id;
    },
    onSuccess: async (quizId) => {
      key.current = null;
      toast.success(t(quiz ? "saved" : "created"));
      // A quiz is also a column of the gradebook.
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: qzk.classAll(schoolId, classId) }),
        queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) }),
      ]);
      onClose();
      if (!quiz) onCreated?.(quizId);
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t(quiz ? "editTitle" : "newTitle")}
      description={t("help")}
      icon={ClipboardCheckIcon}
      submitLabel={t(quiz ? "save" : "create")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (problems.length > 0) {
          setShowProblems(true);
          return;
        }
        save.mutate();
      }}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <div className="flex flex-col gap-4" data-testid="quiz-settings-form">
        <FormField label={t("title")} error={problem("titleRequired", "titleTooLong")}>
          {(props) => <Input {...props} value={state.title} maxLength={MAX_TITLE} autoComplete="off" onChange={(e) => set({ title: e.target.value })} />}
        </FormField>
        <FormField label={t("instructions")} error={problem("instructionsTooLong")}>
          {(props) => <Textarea {...props} value={state.instructions} maxLength={MAX_INSTRUCTIONS} rows={3} onChange={(e) => set({ instructions: e.target.value })} />}
        </FormField>
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label={t("subject")}
            value={state.subjectId}
            onChange={(subjectId) => set({ subjectId })}
            options={subjects.map((s) => ({ value: s.id, label: s.name }))}
            noneLabel={t("noSubject")}
            disabled={!!quiz}
          />
          <SelectField
            label={t("period")}
            value={state.academicPeriodId}
            onChange={(academicPeriodId) => set({ academicPeriodId })}
            options={periods.map((p) => ({ value: p.id, label: p.name }))}
            // The API keeps a period once it is set: it can be changed, not removed.
            noneLabel={quiz?.academicPeriodId ? undefined : t("noPeriod")}
          />
          <FormField label={t("weight")} hint={t("weightHint")} error={problem("weightInvalid")}>
            {(props) => <Input {...props} inputMode="decimal" value={state.weight} onChange={(e) => set({ weight: e.target.value })} />}
          </FormField>
          <FormField label={t("timeLimit")} hint={t("timeLimitHint")} error={problem("timeLimitInvalid")}>
            {(props) => <Input {...props} inputMode="numeric" value={state.timeLimit} onChange={(e) => set({ timeLimit: e.target.value })} />}
          </FormField>
          <FormField label={t("opens")} error={problem("opensInvalid")}>
            {(props) => <Input {...props} type="datetime-local" value={state.opensAt} onChange={(e) => set({ opensAt: e.target.value })} />}
          </FormField>
          <FormField label={t("closes")} error={problem("closesInvalid", "windowOrder")}>
            {(props) => <Input {...props} type="datetime-local" value={state.closesAt} onChange={(e) => set({ closesAt: e.target.value })} />}
          </FormField>
        </div>
        <p className="text-sm text-muted-foreground">{t("zoneNote", { zone })}</p>
        <div className="grid gap-4 sm:grid-cols-2">
          <FormField label={t("attempts")} error={problem("attemptsInvalid")}>
            {(props) => <Input {...props} inputMode="numeric" value={state.attempts} onChange={(e) => set({ attempts: e.target.value })} />}
          </FormField>
          <SelectField
            label={t("scoring")}
            value={state.scoringPolicy}
            onChange={(v) => set({ scoringPolicy: v as ScoringPolicy })}
            options={SCORING_POLICIES.map((value) => ({ value, label: t(`scoringPolicy.${value}`) }))}
          />
        </div>
        <SelectField
          label={t("release")}
          value={state.answersRelease}
          onChange={(v) => set({ answersRelease: v as AnswersRelease })}
          options={ANSWER_RELEASES.map((value) => ({ value, label: t(`releaseOption.${value}`) }))}
          hint={t("releaseHint")}
        />
        <div className="flex flex-col">
          <CheckboxField label={t("shuffleQuestions")} checked={state.shuffleQuestions} onChange={(shuffleQuestions) => set({ shuffleQuestions })} />
          <CheckboxField label={t("shuffleOptions")} checked={state.shuffleOptions} onChange={(shuffleOptions) => set({ shuffleOptions })} />
        </div>
      </div>
    </FormDialog>
  );
}
