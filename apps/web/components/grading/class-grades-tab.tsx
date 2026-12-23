"use client";

import { useQuery } from "@tanstack/react-query";
import { GraduationCapIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { lazy, Suspense, useEffect, useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { fetchPeriods, fetchSubjects, sk, type ClassView } from "@/lib/school/queries";
import { GRADING_GC_MS } from "@/lib/grading/queries";
import { isFeatureOff } from "@/lib/grading/view";
import { cn } from "@/lib/utils";
import { AssessmentFormDialog } from "./assessment-form";
import { AssessmentsList } from "./assessments-list";
import { ClassResultsView } from "./class-results";
import { GradebookGrid } from "./gradebook-grid";
import { MarklistView } from "./marklist-view";
import { PeriodGradesView } from "./period-grades";
import { PlanView } from "./plan-view";
import { useAssessments, useGradingCapabilities, useMarklists } from "./use-grading";
import { ChipCheck } from "@/components/ui/chip";
import { Notice } from "@/components/ui/notice";

type View = "grid" | "assessments" | "period" | "plan" | "marklist" | "results" | "quizzes";
const VIEWS: readonly View[] = ["grid", "assessments", "period", "plan", "marklist", "results", "quizzes"];

/** The quiz screens are loaded when a teacher opens the view. */
const QuizzesView = lazy(() => import("@/components/quizzes/staff/quizzes-view").then((m) => ({ default: m.QuizzesView })));

/** Teaching roles that may be offered "New assessment" (the API decides again: its refusal is shown as it is). */
function offersNewAssessment(cls: Pick<ClassView, "myMembership" | "myTeacherRole">, canManage: boolean): boolean {
  return canManage || (cls.myMembership === "TEACHER" && (cls.myTeacherRole === "LEAD" || cls.myTeacherRole === "CO_TEACHER" || cls.myTeacherRole === "SUBJECT_TEACHER"));
}

/**
 * The class results across subjects are for those who read every subject of the class (its lead and co-teachers and grading
 * readers); a subject teacher is not offered the view (the API refuses it anyway).
 */
function offersClassResults(cls: Pick<ClassView, "myMembership" | "myTeacherRole">, canReadAll: boolean): boolean {
  return canReadAll || (cls.myMembership === "TEACHER" && (cls.myTeacherRole === "LEAD" || cls.myTeacherRole === "CO_TEACHER"));
}

/**
 * The class's grades: assessments, the gradebook grid, the period grades and the subject's assessment plan and marklist for one
 * subject and period at a time, and the class's results of a period. Everything
 * shown and every button follows what the API sent (`canWrite` per column, `GET /grading/capabilities`, the 403s); nothing is
 * derived about which subjects a teacher may grade.
 */
export function ClassGradesTab({ cls }: { cls: ClassView }) {
  const t = useTranslations("school.grading");
  const tq = useTranslations("school.quizzes");
  const { school } = useSchool();
  const classId = cls.id;
  const [view, setView] = useState<View>("grid");
  const [subjectId, setSubjectId] = useState(cls.subjectIds.length === 1 ? (cls.subjectIds[0] ?? "") : "");
  const [periodId, setPeriodId] = useState("");
  const [creating, setCreating] = useState(false);
  // Marks typed and not saved: the subject and period stay as they are until they are saved or discarded.
  const [unsaved, setUnsaved] = useState(0);
  // Questions typed and not saved keep the quiz view (hidden) while another view is open.
  const [quizDirty, setQuizDirty] = useState(false);

  const { query, items } = useAssessments(school.id, classId);
  // The grid needs every assessment of the class (to know which have a rubric): the list is read to its end.
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = query;
  useEffect(() => {
    if (hasNextPage && !isFetchingNextPage) void fetchNextPage();
  }, [hasNextPage, isFetchingNextPage, fetchNextPage]);
  const capabilities = useGradingCapabilities(school.id);
  const canManage = capabilities.data?.canManage === true;

  const subjects = useQuery({ queryKey: sk.subjects(school.id), queryFn: () => fetchSubjects(school.id), staleTime: 5 * 60_000, gcTime: GRADING_GC_MS });
  const periods = useQuery({
    queryKey: sk.periods(school.id, cls.academicYearId),
    queryFn: () => fetchPeriods(school.id, cls.academicYearId),
    staleTime: 5 * 60_000,
    gcTime: GRADING_GC_MS,
  });
  const classSubjects = (subjects.data ?? []).filter((s) => cls.subjectIds.includes(s.id));
  const canCreate = offersNewAssessment(cls, canManage);
  const views = VIEWS.filter((v) => v !== "results" || offersClassResults(cls, capabilities.data?.canReadAll === true));
  // A submitted or approved marklist locks its marks: say so above the grid (the API refuses the write).
  const marklists = useMarklists(school.id, classId, subjectId, periodId);
  const marksLocked = marklists.data?.some((m) => m.status === "SUBMITTED" || m.status === "APPROVED") === true;

  return (
    <section aria-labelledby="class-grades-title" className="flex flex-col gap-4" data-testid="class-grades">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 id="class-grades-title" className="text-title2">
            {t("tab.title")}
          </h2>
          <p className="text-sm text-muted-foreground">{t("tab.help")}</p>
        </div>
        {canCreate ? (
          <Button type="button" onClick={() => setCreating(true)} data-testid="assessment-new">
            <PlusIcon aria-hidden />
            {t("tab.new")}
          </Button>
        ) : null}
      </div>

      {query.isError && isFeatureOff(query.error) ? (
        <EmptyNotice icon={GraduationCapIcon}>{t("off")}</EmptyNotice>
      ) : query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("tab.loadFailed"))} onRetry={() => void query.refetch()} />
      ) : (
        <>
          <div className="grid gap-3 sm:grid-cols-2" hidden={view === "quizzes"}>
            <SelectField
              label={t("filters.subject")}
              value={subjectId}
              onChange={setSubjectId}
              options={classSubjects.map((s) => ({ value: s.id, label: s.name }))}
              noneLabel={t("filters.allSubjects")}
              disabled={unsaved > 0}
              hint={unsaved > 0 ? t("filters.locked") : undefined}
            />
            <SelectField
              label={t("filters.period")}
              value={periodId}
              onChange={setPeriodId}
              options={(periods.data ?? []).map((p) => ({ value: p.id, label: p.name }))}
              noneLabel={t("filters.allPeriods")}
              disabled={unsaved > 0}
            />
          </div>

          <div role="group" aria-label={t("views.label")} className="flex flex-wrap gap-2">
            {views.map((value) => (
              <button
                key={value}
                type="button"
                aria-pressed={view === value}
                onClick={() => setView(value)}
                data-testid={`grades-view-${value}`}
                className={cn("inline-flex min-h-10 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", view === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
              >
                <ChipCheck selected={view === value} />
                {value === "quizzes" ? tq("tab") : t(`views.${value}`)}
              </button>
            ))}
          </div>

          {/* The grid stays mounted while another view is open, so marks typed and not yet saved are not lost. */}
          <div hidden={view !== "grid"}>
            {marksLocked ? (
              <Notice tone="neutral" role="status" data-testid="grid-marklist-locked" className="mb-3">
                {t("grid.marklistLocked")}
              </Notice>
            ) : null}
            <GradebookGrid
              key={`${subjectId}:${periodId}`}
              schoolId={school.id}
              classId={classId}
              subjectId={subjectId}
              periodId={periodId}
              assessments={items}
              subjects={classSubjects}
              periods={periods.data ?? []}
              canManage={canManage}
              onDirtyChange={setUnsaved}
            />
          </div>
          {view === "assessments" ? (
            <AssessmentsList
              schoolId={school.id}
              classId={classId}
              subjectNames={Object.fromEntries(classSubjects.map((s) => [s.id, s.name]))}
              periodNames={Object.fromEntries((periods.data ?? []).map((p) => [p.id, p.name]))}
              canManage={canManage}
              subjects={classSubjects}
              periods={periods.data ?? []}
              onNew={canCreate ? () => setCreating(true) : undefined}
            />
          ) : null}
          {view === "period" ? <PeriodGradesView schoolId={school.id} classId={classId} subjectId={subjectId} periodId={periodId} canManage={canManage} /> : null}
          {view === "plan" ? (
            <PlanView key={`${subjectId}:${periodId}`} schoolId={school.id} classId={classId} subjectId={subjectId} periodId={periodId} assessments={items} canEdit={canCreate} />
          ) : null}
          {view === "marklist" ? (
            <MarklistView
              key={`${subjectId}:${periodId}`}
              schoolId={school.id}
              classId={classId}
              subjectId={subjectId}
              periodId={periodId}
              assessments={items}
              canOpen={canCreate}
              onShowPlan={() => setView("plan")}
            />
          ) : null}
          {view === "results" ? <ClassResultsView key={periodId} schoolId={school.id} classId={classId} periodId={periodId} canTakeBack={canManage} /> : null}
          {view === "quizzes" || quizDirty ? (
            <div hidden={view !== "quizzes"}>
              <Suspense fallback={<LoadingRows rows={3} />}>
                <QuizzesView
                  classId={classId}
                  subjects={classSubjects}
                  periods={periods.data ?? []}
                  subjectId={subjectId}
                  periodId={periodId}
                  canCreate={canCreate}
                  onShowAssessments={() => setView("assessments")}
                  onDirtyChange={setQuizDirty}
                />
              </Suspense>
            </div>
          ) : null}
        </>
      )}

      {creating ? (
        <AssessmentFormDialog
          schoolId={school.id}
          classId={classId}
          mode={{ kind: "create" }}
          subjects={classSubjects}
          periods={periods.data ?? []}
          defaultSubjectId={subjectId}
          defaultPeriodId={periodId}
          onClose={() => setCreating(false)}
        />
      ) : null}
    </section>
  );
}
