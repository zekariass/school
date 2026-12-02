"use client";

import { useQuery } from "@tanstack/react-query";
import { GraduationCapIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { fetchPeriods, fetchSubjects, sk, type ClassView } from "@/lib/school/queries";
import { GRADING_GC_MS } from "@/lib/grading/queries";
import { isFeatureOff, tabAvailable } from "@/lib/grading/view";
import { cn } from "@/lib/utils";
import { AssessmentFormDialog } from "./assessment-form";
import { AssessmentsList } from "./assessments-list";
import { GradebookGrid } from "./gradebook-grid";
import { PeriodGradesView } from "./period-grades";
import { useAssessments, useGradingCapabilities } from "./use-grading";

type View = "grid" | "assessments" | "period";
const VIEWS: readonly View[] = ["grid", "assessments", "period"];

/**
 * Whether the class page offers the Grades tab: the first page of the class's assessments is asked once (the same query the
 * tab uses) and the tab is shown unless the API says the school has not turned grading on (a 403 `grading.feature_disabled`).
 * While the answer is not in, the tab is not shown.
 */
export function useGradesTab(schoolId: string, classId: string): boolean {
  const { query } = useAssessments(schoolId, classId);
  return tabAvailable(query);
}

/** Teaching roles that may be offered "New assessment" (the API decides again: its refusal is shown as it is). */
function offersNewAssessment(cls: Pick<ClassView, "myMembership" | "myTeacherRole">, canManage: boolean): boolean {
  return canManage || (cls.myMembership === "TEACHER" && (cls.myTeacherRole === "LEAD" || cls.myTeacherRole === "CO_TEACHER" || cls.myTeacherRole === "SUBJECT_TEACHER"));
}

/**
 * The class's grades: assessments, the gradebook grid and the period grades, for one subject and period at a time. Everything
 * shown and every button follows what the API sent (`canWrite` per column, `GET /grading/capabilities`, the 403s); nothing is
 * derived about which subjects a teacher may grade.
 */
export function ClassGradesTab({ cls }: { cls: ClassView }) {
  const t = useTranslations("school.grading");
  const { school } = useSchool();
  const classId = cls.id;
  const [view, setView] = useState<View>("grid");
  const [subjectId, setSubjectId] = useState(cls.subjectIds.length === 1 ? (cls.subjectIds[0] ?? "") : "");
  const [periodId, setPeriodId] = useState("");
  const [creating, setCreating] = useState(false);
  // Marks typed and not saved: the subject and period stay as they are until they are saved or discarded.
  const [unsaved, setUnsaved] = useState(0);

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

  return (
    <section aria-labelledby="class-grades-title" className="flex flex-col gap-4" data-testid="class-grades">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 id="class-grades-title" className="text-xl font-bold">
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
          <div className="grid gap-3 sm:grid-cols-2">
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
            {VIEWS.map((value) => (
              <button
                key={value}
                type="button"
                aria-pressed={view === value}
                onClick={() => setView(value)}
                data-testid={`grades-view-${value}`}
                className={cn("min-h-10 rounded-full border px-4 text-sm font-medium", view === value ? "border-primary bg-primary text-primary-foreground" : "hover:bg-accent")}
              >
                {t(`views.${value}`)}
              </button>
            ))}
          </div>

          {/* The grid stays mounted while another view is open, so marks typed and not yet saved are not lost. */}
          <div hidden={view !== "grid"}>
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
