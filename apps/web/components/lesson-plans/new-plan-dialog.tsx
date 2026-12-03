"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { NotebookPenIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Input } from "@/components/ui/input";
import { useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { lessonPlanPath } from "@/lib/lesson-plans/paths";
import { buildCreateBody, initialNewPlan, newPlanProblems, parentLevel, weekOf, type NewPlanProblem, type NewPlanState } from "@/lib/lesson-plans/plan";
import { createPlan, lpk } from "@/lib/lesson-plans/queries";
import { LEVELS, LIMITS, type Level } from "@/lib/lesson-plans/types";
import { localDateIn } from "@/lib/timetable/week";
import { TemplateChoice } from "./template-field";
import { useClassChoices, useParentChoices, usePeriods, useSubjects } from "./use-lesson-plans";

/**
 * A new plan: its level, class, subject, title, format and dates. The classes offered are those the person teaches (the API
 * decides who may write for a subject and says so). What is written in the sections comes next, on the plan's own page.
 */
export function NewPlanDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.lessonPlans.create");
  const tl = useTranslations("school.lessonPlans.levels");
  const tp = useTranslations("school.lessonPlans.problems");
  const { school } = useSchool();
  const router = useRouter();
  const queryClient = useQueryClient();
  const formatDate = useFormatDate();
  const [state, setState] = useState<NewPlanState>(() => initialNewPlan(localDateIn(school.timezone, new Date())));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const set = (patch: Partial<NewPlanState>) => setState((prev) => ({ ...prev, ...patch }));

  const classes = useClassChoices(true);
  const subjects = useSubjects();
  // An assistant never writes a plan: their classes are not offered (the API refuses them anyway).
  const offered = (classes.data ?? []).filter((c) => c.myTeacherRole !== "ASSISTANT");
  const chosenClass = offered.find((c) => c.id === state.classId);
  const classSubjects = (subjects.data ?? []).filter((s) => s.active && chosenClass?.subjectIds.includes(s.id));
  const periods = usePeriods(state.planLevel === "TERM" ? chosenClass?.academicYearId : undefined);
  const up = parentLevel(state.planLevel);
  const parents = useParentChoices(up, state.classId, state.subjectId);
  const parentOptions = (parents.data?.items ?? []).filter((p) => p.status !== "ARCHIVED");
  const week = state.planLevel === "WEEKLY" ? weekOf(state.weekDate) : null;

  const problems = newPlanProblems(state);
  const problemOf = (...which: NewPlanProblem[]) => {
    const found = showProblems ? problems.find((p) => which.includes(p)) : undefined;
    return found ? tp(found, { max: LIMITS.title }) : null;
  };

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const body = buildCreateBody(state);
      const fingerprint = JSON.stringify(body);
      if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
      return createPlan(school.id, body, key.current.key);
    },
    onSuccess: async (created) => {
      key.current = null;
      queryClient.setQueryData(lpk.plan(school.id, created.plan.id), created);
      await queryClient.invalidateQueries({ queryKey: lpk.lists(school.id) });
      toast.success(t("created"));
      onClose();
      router.push(lessonPlanPath(school.slug, created.plan.id));
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t("title")}
      description={t("help")}
      icon={NotebookPenIcon}
      submitLabel={t("submit")}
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
      className="sm:max-w-xl"
    >
      <div className="flex flex-col gap-4" data-testid="lesson-plan-new-form">
        <SelectField
          label={t("level")}
          value={state.planLevel}
          onChange={(value) => set({ planLevel: value as Level, templateId: "", parentPlanId: "", academicPeriodId: "" })}
          options={LEVELS.map((value) => ({ value, label: tl(value) }))}
        />
        <SelectField
          label={t("class")}
          value={state.classId}
          onChange={(classId) => set({ classId, subjectId: "", parentPlanId: "", academicPeriodId: "" })}
          placeholder={t("choose")}
          hint={classes.data && offered.length === 0 ? t("noClasses") : undefined}
          options={offered.map((c) => ({ value: c.id, label: c.name }))}
          error={problemOf("classRequired")}
        />
        <SelectField
          label={t("subject")}
          value={state.subjectId}
          onChange={(subjectId) => set({ subjectId, parentPlanId: "" })}
          placeholder={t("choose")}
          disabled={!chosenClass}
          hint={chosenClass && subjects.data && classSubjects.length === 0 ? t("noSubjects") : undefined}
          options={classSubjects.map((s) => ({ value: s.id, label: s.name }))}
          error={problemOf("subjectRequired")}
        />
        <FormField label={t("planTitle")} error={problemOf("titleRequired", "titleTooLong")}>
          {(props) => <Input {...props} value={state.title} onChange={(e) => set({ title: e.target.value })} autoComplete="off" data-testid="lesson-plan-new-title" />}
        </FormField>

        {state.planLevel === "TERM" ? (
          <SelectField
            label={t("term")}
            value={state.academicPeriodId}
            onChange={(academicPeriodId) => set({ academicPeriodId })}
            placeholder={t("choose")}
            disabled={!chosenClass}
            options={(periods.data ?? []).map((p) => ({ value: p.id, label: p.name }))}
            error={problemOf("periodRequired")}
          />
        ) : null}
        {state.planLevel === "WEEKLY" ? (
          <FormField
            label={t("week")}
            hint={week ? t("weekRange", { from: formatDate(week.from), to: formatDate(week.to) }) : t("weekHint")}
            error={problemOf("weekRequired")}
          >
            {(props) => <Input {...props} type="date" value={state.weekDate} onChange={(e) => set({ weekDate: e.target.value })} />}
          </FormField>
        ) : null}
        {state.planLevel === "DAILY" ? (
          <FormField label={t("date")} hint={state.planDate ? formatDate(state.planDate) : undefined} error={problemOf("dateRequired")}>
            {(props) => <Input {...props} type="date" value={state.planDate} onChange={(e) => set({ planDate: e.target.value })} />}
          </FormField>
        ) : null}

        {up ? (
          <SelectField
            label={t("parent", { level: tl(up) })}
            value={state.parentPlanId}
            onChange={(parentPlanId) => set({ parentPlanId })}
            noneLabel={t("noParent")}
            disabled={!state.classId || !state.subjectId}
            options={parentOptions.map((p) => ({ value: p.id, label: p.title }))}
          />
        ) : null}

        <TemplateChoice level={state.planLevel} value={state.templateId} onChange={(templateId) => set({ templateId })} />
      </div>
    </FormDialog>
  );
}
