"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { BabyIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useDisplayPlace } from "@/components/display-context";
import { FormDialog } from "@/components/school/form-dialog";
import { ChoiceSelect } from "@/components/tutor-directory/choice-select";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Input } from "@/components/ui/input";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchCurriculum } from "@/lib/tutor-directory/queries";
import { levelsOf, localName } from "@/lib/tutor-directory/view";
import { EMPTY_LEARNER, FIRST_NAME_MAX, createBody, draftOf, hasProblems, learnerProblems, updateBody, type LearnerDraft } from "@/lib/tutoring/learners";
import { createLearner, tgk, updateLearner } from "@/lib/tutoring/queries";
import { civilMonthIn } from "@/lib/tutoring/week";
import type { Learner, LearnerCreate, LearnerUpdate } from "@/lib/tutoring/types";

/** The month's name in the viewer's language ("March"), from its number. */
export function monthName(month: number, locale: string): string {
  return new Intl.DateTimeFormat(locale, { month: "long", timeZone: "UTC" }).format(new Date(Date.UTC(2024, month - 1, 1)));
}

/**
 * Adds a child or edits one the adult added: a first name, the month and year of birth and, optionally, the school grade.
 * Nothing else is asked (no surname, photo, school or contact). What is typed lives in this dialog's state only and is gone
 * when it closes; the API's refusal is shown inline in its own words. `now` is the form's clock (tests).
 */
export function LearnerDialog({ learner, now, onClose }: { learner?: Learner; now?: { year: number; month: number }; onClose: () => void }) {
  const t = useTranslations("tutoring.learners");
  const locale = useLocale();
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const [draft, setDraft] = useState<LearnerDraft>(learner ? draftOf(learner) : EMPTY_LEARNER);
  const [submitted, setSubmitted] = useState(false);
  // "This month" is the month on the person's own calendar (their zone, D42), not the device's.
  const zone = useDisplayPlace()?.timeZone;
  const [clock] = useState(() => now ?? civilMonthIn(Date.now(), zone));
  const curriculum = useQuery({ queryKey: dk.curriculum, queryFn: fetchCurriculum, gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });
  const problems = learnerProblems(draft, clock);
  const shown = submitted ? problems : {};
  const set = (patch: Partial<LearnerDraft>) => setDraft((current) => ({ ...current, ...patch }));
  const levels = levelsOf(curriculum.data?.levels, undefined).flatMap((l) => (l.id ? [{ value: l.id, label: localName(l.name, locale) || l.code || l.id }] : []));

  // Adding a child keeps its `Idempotency-Key` while the same form is retried (the hook renews it after a success).
  const save = useTutorMutation(
    async (vars: { create: LearnerCreate } | { update: LearnerUpdate | null }, key) => {
      if ("create" in vars) return createLearner(vars.create, key);
      return vars.update && learner?.id ? updateLearner(learner.id, vars.update) : (learner as Learner);
    },
    async () => {
      await queryClient.invalidateQueries({ queryKey: tgk.learners });
      onClose();
    },
  );

  return (
    <FormDialog
      title={learner ? t("editTitle") : t("addTitle")}
      description={t("formHint")}
      icon={BabyIcon}
      submitLabel={learner ? t("saveChanges") : t("add")}
      pending={save.isPending}
      error={save.isError ? problemText(save.error, t("saveFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setSubmitted(true);
        if (hasProblems(problems)) return;
        save.mutate(learner?.id ? { update: updateBody(draft, learner) } : { create: createBody(draft) });
      }}
    >
      <FormField label={t("firstName")} hint={t("firstNameHint", { max: FIRST_NAME_MAX })} error={shown.firstName ? t(`problem.${shown.firstName}`, { max: FIRST_NAME_MAX }) : null}>
        {(props) => <Input {...props} autoComplete="off" maxLength={FIRST_NAME_MAX * 2} value={draft.firstName} onChange={(e) => set({ firstName: e.target.value })} />}
      </FormField>
      <div className="grid grid-cols-2 gap-3">
        <FormField label={t("birthMonth")} error={shown.birthMonth ? t(`problem.${shown.birthMonth}`) : null}>
          {(props) => (
            <ChoiceSelect
              {...props}
              value={draft.birthMonth}
              noneLabel={t("choose")}
              options={Array.from({ length: 12 }, (_, i) => ({ value: String(i + 1), label: monthName(i + 1, locale) }))}
              onChange={(birthMonth) => set({ birthMonth })}
            />
          )}
        </FormField>
        <FormField label={t("birthYear")} error={shown.birthYear ? t(`problem.${shown.birthYear}`) : null}>
          {(props) => <Input {...props} inputMode="numeric" autoComplete="off" maxLength={4} value={draft.birthYear} onChange={(e) => set({ birthYear: e.target.value })} />}
        </FormField>
      </div>
      {levels.length > 0 ? (
        <FormField label={t("grade")} hint={t("gradeHint")}>
          {(props) => <ChoiceSelect {...props} value={draft.gradeLevelId} noneLabel={t("notSet")} options={levels} onChange={(gradeLevelId) => set({ gradeLevelId })} />}
        </FormField>
      ) : null}
    </FormDialog>
  );
}
