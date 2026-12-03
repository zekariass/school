"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ListChecksIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import {
  buildCreateBody,
  buildUpdateBody,
  formFromAssessment,
  formProblems,
  hasChanges,
  initialForm,
  submissionFingerprint,
  type AssessmentFormState,
  type FormProblem,
} from "@/lib/grading/form";
import { createAssessment, gk, updateAssessment } from "@/lib/grading/queries";
import type { Assessment, AssessmentType } from "@/lib/grading/types";
import { CREATABLE_TYPES, MAX_TITLE } from "@/lib/grading/view";
import type { AcademicPeriod, Subject } from "@/lib/school/queries";
import { useRubrics, useSchemes } from "./use-grading";

export type AssessmentFormMode = { kind: "create" } | { kind: "edit"; assessment: Assessment };

/**
 * A new assessment (an exam, project, participation or custom task) or the edit of one that is not published. The kind, the
 * subject, the period, the date, the maximum, the weight, the scheme and a rubric are chosen here; once marks are entered the
 * maximum, scheme and rubric are fixed (the API answers 409 and its sentence is shown). The form keeps what was typed when the
 * API refuses, and a retry of the same form carries the same `Idempotency-Key`.
 */
export function AssessmentFormDialog({
  schoolId,
  classId,
  mode,
  subjects,
  periods,
  defaultSubjectId = "",
  defaultPeriodId = "",
  onClose,
}: {
  schoolId: string;
  classId: string;
  mode: AssessmentFormMode;
  subjects: readonly Subject[];
  periods: readonly AcademicPeriod[];
  defaultSubjectId?: string;
  defaultPeriodId?: string;
  onClose: () => void;
}) {
  const t = useTranslations("school.grading.form");
  const tp = useTranslations("school.grading.form.problems");
  const tt = useTranslations("school.grading.types");
  const queryClient = useQueryClient();
  const editing = mode.kind === "edit";
  const [state, setState] = useState<AssessmentFormState>(() =>
    mode.kind === "edit" ? formFromAssessment(mode.assessment) : { ...initialForm(), subjectId: defaultSubjectId, academicPeriodId: defaultPeriodId },
  );
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const schemes = useSchemes(schoolId);
  const rubrics = useRubrics(schoolId);
  const problems = formProblems(state);
  const set = (patch: Partial<AssessmentFormState>) => setState((prev) => ({ ...prev, ...patch }));
  const marked = editing && mode.assessment.counts.marked + mode.assessment.counts.absent + mode.assessment.counts.excused > 0;
  const kindLocked = editing;
  const fieldError = (...which: FormProblem[]) => {
    const found = showProblems ? problems.find((p) => which.includes(p)) : undefined;
    return found ? tp(found, { max: MAX_TITLE }) : null;
  };

  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (mode.kind === "create") {
        const body = buildCreateBody(state);
        const fingerprint = submissionFingerprint(body);
        if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
        return createAssessment(schoolId, classId, body, key.current.key);
      }
      const body = buildUpdateBody(state, mode.assessment);
      if (!hasChanges(body)) return mode.assessment;
      return updateAssessment(schoolId, classId, mode.assessment.id, body);
    },
    onSuccess: async () => {
      key.current = null;
      toast.success(t(editing ? "saved" : "created"));
      await queryClient.invalidateQueries({ queryKey: gk.all });
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  function submit() {
    setError(null);
    if (problems.length > 0) {
      setShowProblems(true);
      return;
    }
    save.mutate();
  }

  const ownSchemes = (schemes.data ?? []).filter((s) => !s.template);
  const rubricChosen = state.rubricId !== "";
  // A quiz's maximum is the total of its questions' points.
  const ofQuiz = state.assessmentType === "QUIZ";

  return (
    <FormDialog
      title={t(editing ? "editTitle" : "newTitle")}
      description={t("help")}
      icon={ListChecksIcon}
      submitLabel={editing ? t("save") : t("create")}
      pending={save.isPending}
      error={error}
      onSubmit={submit}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <div className="flex flex-col gap-4" data-testid="assessment-form">
        <FormField label={t("title")} error={fieldError("titleRequired", "titleTooLong")}>
          {(props) => <Input {...props} value={state.title} maxLength={MAX_TITLE} onChange={(e) => set({ title: e.target.value })} data-testid="assessment-title" />}
        </FormField>

        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label={t("type")}
            value={state.assessmentType}
            onChange={(v) => set({ assessmentType: v as AssessmentType })}
            options={(editing ? [state.assessmentType] : CREATABLE_TYPES).map((value) => ({ value, label: tt(value) }))}
            disabled={kindLocked}
          />
          <SelectField
            label={t("subject")}
            value={state.subjectId}
            onChange={(subjectId) => set({ subjectId })}
            options={subjects.map((s) => ({ value: s.id, label: s.name }))}
            noneLabel={t("noSubject")}
            hint={t("subjectHint")}
            disabled={editing}
          />
          <SelectField
            label={t("period")}
            value={state.academicPeriodId}
            onChange={(academicPeriodId) => set({ academicPeriodId })}
            options={periods.map((p) => ({ value: p.id, label: p.name }))}
            noneLabel={t("noPeriod")}
            hint={t("periodHint")}
          />
          <FormField label={t("date")} error={fieldError("dateInvalid")}>
            {(props) => <Input {...props} type="date" value={state.assessedOn} onChange={(e) => set({ assessedOn: e.target.value })} data-testid="assessment-date" />}
          </FormField>
        </div>

        <SelectField
          label={t("rubric")}
          value={state.rubricId}
          onChange={(rubricId) => set({ rubricId })}
          options={(rubrics.data ?? []).map((r) => ({ value: r.id, label: r.title }))}
          noneLabel={t("noRubric")}
          hint={marked ? t("lockedAfterMarks") : t("rubricHint")}
          disabled={marked}
        />

        <div className="grid gap-4 sm:grid-cols-2">
          <FormField label={t("max")} hint={rubricChosen ? t("maxFromRubric") : t("maxHint")} error={fieldError("maxRequired", "maxInvalid")}>
            {(props) => (
              <Input
                {...props}
                inputMode="decimal"
                value={state.maxScore}
                disabled={rubricChosen || marked || ofQuiz}
                onChange={(e) => set({ maxScore: e.target.value })}
                data-testid="assessment-max"
              />
            )}
          </FormField>
          <FormField label={t("weight")} hint={t("weightHint")} error={fieldError("weightInvalid")}>
            {(props) => <Input {...props} inputMode="decimal" value={state.weight} onChange={(e) => set({ weight: e.target.value })} data-testid="assessment-weight" />}
          </FormField>
        </div>

        <SelectField
          label={t("scheme")}
          value={state.gradingSchemeId}
          onChange={(gradingSchemeId) => set({ gradingSchemeId })}
          options={ownSchemes.map((s) => ({ value: s.id, label: s.name }))}
          noneLabel={t("defaultScheme")}
          hint={marked ? t("lockedAfterMarks") : t("schemeHint")}
          disabled={marked}
        />
      </div>
    </FormDialog>
  );
}
