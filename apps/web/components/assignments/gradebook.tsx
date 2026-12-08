"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { BookOpenCheckIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import {
  addressedStudents,
  groupMarkBody,
  groupMarkForm,
  linkBody,
  linkCandidates,
  linkForm,
  linkProblems,
  scoreEntries,
  scoreText,
  type LinkFormState,
} from "@/lib/assignments/gradebook";
import {
  ak,
  ASSIGNMENTS_GC_MS,
  deleteGradebookLink,
  deleteGroupMark,
  fetchGradebookLink,
  fetchGroups,
  putGradebookLink,
  putGroupMark,
} from "@/lib/assignments/queries";
import type { Assignment, AssignmentGroup, GradebookLink } from "@/lib/assignments/types";
import { rejectionKey } from "@/lib/grading/entry";
import { fetchAssessmentResults, fetchAssessments, gk, writeResults } from "@/lib/grading/queries";
import type { Assessment, AssessmentResults } from "@/lib/grading/types";
import { fetchPeriods, fetchSubjects, sk, type ClassView } from "@/lib/school/queries";

const base = { gcTime: ASSIGNMENTS_GC_MS, retry: false, staleTime: 20_000 } as const;

/** What changes after a link, a mark or a score: the assignment's screens and the gradebook's. */
function useRefresh() {
  const queryClient = useQueryClient();
  return () => Promise.all([queryClient.invalidateQueries({ queryKey: ak.all }), queryClient.invalidateQueries({ queryKey: gk.all })]);
}

/**
 * "Counts in the gradebook", for the assignment's reviewing teachers: the choice, and the score entry that goes with it. Scores
 * are drafts of the gradebook: families see them only once they are published there. Hidden while the school has grading off.
 */
export function GradebookSection({ assignment, cls }: { assignment: Assignment; cls: ClassView | undefined }) {
  const t = useTranslations("school.assignments.gradebook");
  const { school } = useSchool();
  const refresh = useRefresh();
  const [dialog, setDialog] = useState<"link" | "unlink" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const link = useQuery({ queryKey: ak.gradebook(school.id, assignment.id), queryFn: () => fetchGradebookLink(school.id, assignment.id), ...base });
  const unlink = useMutation({
    gcTime: 0,
    mutationFn: () => deleteGradebookLink(school.id, assignment.id),
    onSuccess: async () => {
      await refresh();
      toast.success(t("unlinked"));
      setDialog(null);
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  if (link.data && !link.data.enabled) return null;
  const assessment = link.data?.assessment;

  return (
    <section aria-labelledby="assignment-gradebook-title" className="flex flex-col gap-4 rounded-2xl border bg-card p-5" data-testid="assignment-gradebook">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="assignment-gradebook-title" className="text-xl font-bold">
          {t("title")}
        </h2>
        {link.data?.canChange ? (
          <div className="flex flex-wrap gap-2">
            <Button type="button" variant={assessment ? "outline" : "default"} onClick={() => setDialog("link")} data-testid="gradebook-link">
              <BookOpenCheckIcon aria-hidden />
              {assessment ? t("change") : t("count")}
            </Button>
            {assessment ? (
              <Button type="button" variant="outline" onClick={() => setDialog("unlink")} data-testid="gradebook-unlink">
                {t("stop")}
              </Button>
            ) : null}
          </div>
        ) : null}
      </div>

      {link.isPending ? (
        <LoadingRows rows={2} />
      ) : link.isError ? (
        <ErrorNotice message={errorMessage(link.error, t("failed"))} onRetry={() => void link.refetch()} />
      ) : !assessment ? (
        <p className="text-sm text-muted-foreground" data-testid="gradebook-not-counted">
          {t("notCounted")}
        </p>
      ) : (
        <Linked assignment={assignment} link={link.data} assessment={assessment} />
      )}

      {dialog === "link" && link.data ? <LinkDialog assignment={assignment} cls={cls} current={assessment} onClose={() => setDialog(null)} /> : null}
      {dialog === "unlink" ? (
        <ConfirmDialog
          title={t("stopTitle")}
          description={t("stopBody")}
          confirmLabel={t("stop")}
          pending={unlink.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            unlink.mutate();
          }}
          onClose={() => {
            setDialog(null);
            setError(null);
          }}
        />
      ) : null}
    </section>
  );
}

function Linked({ assignment, link, assessment }: { assignment: Assignment; link: GradebookLink; assessment: Assessment }) {
  const t = useTranslations("school.assignments.gradebook");
  const { school } = useSchool();
  const published = assessment.status === "PUBLISHED";

  return (
    <>
      <p className="font-medium" data-testid="gradebook-counted">
        {t("counted", { max: String(assessment.maxScore ?? ""), weight: String(assessment.weight ?? 0) })}
      </p>
      <p className="text-sm text-muted-foreground">{published ? t("published") : t("notPublished")}</p>
      {link.planActive && !assessment.assessmentPlanComponentId ? (
        <p role="status" className="rounded-xl bg-muted p-3 text-sm font-medium" data-testid="gradebook-plan-note">
          {t("planNote")}
        </p>
      ) : null}
      <Link href={`/s/${encodeURIComponent(school.slug)}/classes/${assignment.classId}?tab=grades`} className="inline-flex min-h-11 items-center self-start text-sm font-medium text-primary hover:underline">
        {t("openGradebook")}
      </Link>
      {assignment.groupWork ? <GroupScores assignment={assignment} /> : <Scores assignment={assignment} assessment={assessment} />}
    </>
  );
}

function LinkDialog({ assignment, cls, current, onClose }: { assignment: Assignment; cls: ClassView | undefined; current: Assessment | undefined; onClose: () => void }) {
  const t = useTranslations("school.assignments.gradebook");
  const { school } = useSchool();
  const refresh = useRefresh();
  const [state, setState] = useState<LinkFormState>(() => linkForm(assignment, current));
  const [tried, setTried] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const set = (patch: Partial<LinkFormState>) => setState((prev) => ({ ...prev, ...patch }));
  const subjects = useQuery({ queryKey: sk.subjects(school.id), queryFn: () => fetchSubjects(school.id), ...base });
  const periods = useQuery({
    queryKey: sk.periods(school.id, cls?.academicYearId ?? "none"),
    queryFn: () => fetchPeriods(school.id, cls!.academicYearId),
    enabled: !!cls,
    ...base,
  });
  // The newest page of the class's assessments: an older one is linked after the gradebook is tidied, which is rare.
  const assessments = useQuery({
    queryKey: ak.linkCandidates(school.id, assignment.id),
    queryFn: () => fetchAssessments(school.id, assignment.classId),
    enabled: !current,
    ...base,
  });
  const candidates = linkCandidates(assessments.data?.items ?? [], assignment.subjectId);
  const problems = linkProblems(state);
  const marked = !!current && current.counts.marked + current.counts.absent + current.counts.excused > 0;
  const existing = !current && state.assessmentId !== "";

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => putGradebookLink(school.id, assignment.id, linkBody(state, current)),
    onSuccess: async () => {
      await refresh();
      toast.success(t("saved"));
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  return (
    <FormDialog
      title={current ? t("change") : t("count")}
      description={t("help")}
      icon={BookOpenCheckIcon}
      submitLabel={t("save")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        setTried(true);
        if (problems.length === 0) save.mutate();
      }}
      onClose={onClose}
    >
      <div className="flex flex-col gap-4" data-testid="gradebook-form">
        {!current ? (
          <SelectField
            label={t("assessment")}
            value={state.assessmentId}
            onChange={(assessmentId) => set({ assessmentId })}
            options={candidates.map((a) => ({ value: a.id, label: a.title }))}
            noneLabel={t("newAssessment")}
            hint={t("assessmentHint")}
          />
        ) : null}
        {!existing ? (
          <>
            {!current && !assignment.subjectId ? (
              <SelectField
                label={t("subject")}
                value={state.subjectId}
                onChange={(subjectId) => set({ subjectId })}
                options={(subjects.data ?? []).filter((s) => cls?.subjectIds.includes(s.id)).map((s) => ({ value: s.id, label: s.name }))}
                noneLabel={t("noSubject")}
              />
            ) : null}
            <SelectField
              label={t("period")}
              value={state.academicPeriodId}
              onChange={(academicPeriodId) => set({ academicPeriodId })}
              options={(periods.data ?? []).map((p) => ({ value: p.id, label: p.name }))}
              noneLabel={t("noPeriod")}
              hint={t("periodHint")}
            />
            <div className="grid gap-4 sm:grid-cols-2">
              <FormField label={t("max")} hint={marked ? t("maxLocked") : undefined} error={tried && problems.includes("maxRequired") ? t("maxRequired") : tried && problems.includes("maxInvalid") ? t("maxInvalid") : null}>
                {(props) => <Input {...props} inputMode="decimal" value={state.maxScore} disabled={marked} onChange={(e) => set({ maxScore: e.target.value })} data-testid="gradebook-max" />}
              </FormField>
              <FormField label={t("weight")} hint={t("weightHint")} error={tried && problems.includes("weightInvalid") ? t("weightInvalid") : null}>
                {(props) => <Input {...props} inputMode="decimal" value={state.weight} onChange={(e) => set({ weight: e.target.value })} data-testid="gradebook-weight" />}
              </FormField>
            </div>
          </>
        ) : null}
      </div>
    </FormDialog>
  );
}

/** One score per student (individual work): the gradebook's own bulk write, so conflicts and locks are the gradebook's. */
function Scores({ assignment, assessment }: { assignment: Assignment; assessment: Assessment }) {
  const t = useTranslations("school.assignments.gradebook");
  const { school } = useSchool();
  const results = useQuery({
    queryKey: ak.scores(school.id, assignment.id),
    queryFn: () => fetchAssessmentResults(school.id, assignment.classId, assessment.id),
    ...base,
    refetchOnWindowFocus: false,
  });
  if (results.isPending) return <LoadingRows rows={3} />;
  if (results.isError) return <ErrorNotice message={errorMessage(results.error, t("failed"))} onRetry={() => void results.refetch()} />;
  return <ScoreList assignment={assignment} data={results.data} />;
}

function ScoreList({ assignment, data }: { assignment: Assignment; data: AssessmentResults }) {
  const t = useTranslations("school.assignments.gradebook");
  const tr = useTranslations("school.grading.grid.rejected");
  const { school } = useSchool();
  const refresh = useRefresh();
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [problems, setProblems] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const students = addressedStudents(data.students, assignment);
  const results = new Map(data.results.map((r) => [r.studentId, r]));
  const editable = data.canWrite && data.assessment.status !== "PUBLISHED";
  const { entries, invalid } = scoreEntries(drafts, data.results);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => writeResults(school.id, assignment.classId, data.assessment.id, entries),
    onSuccess: async (written) => {
      const next: Record<string, string> = {};
      const kept: Record<string, string> = {};
      for (const o of written.outcomes) {
        if (o.outcome === "SAVED" || o.outcome === "UNCHANGED") continue;
        next[o.studentId] = o.outcome === "CONFLICT" ? t("conflict") : tr(rejectionKey(o.code));
        kept[o.studentId] = drafts[o.studentId] ?? "";
      }
      setProblems(next);
      await refresh();
      setDrafts(kept);
      if (Object.keys(next).length === 0) toast.success(t("scoresSaved"));
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  if (students.length === 0) return <EmptyNotice icon={BookOpenCheckIcon}>{t("noStudents")}</EmptyNotice>;
  return (
    <form
      className="flex flex-col gap-3"
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        setError(null);
        if (invalid.length > 0) {
          setProblems(Object.fromEntries(invalid.map((id) => [id, t("scoreInvalid")])));
          return;
        }
        if (entries.length > 0) save.mutate();
      }}
    >
      <h3 className="text-lg font-bold">{t("scores")}</h3>
      {editable ? <p className="text-sm text-muted-foreground">{t("scoresHelp")}</p> : null}
      <ul className="flex flex-col gap-2">
        {students.map((s) => (
          <li key={s.studentId} className="flex flex-wrap items-center gap-3" data-testid="gradebook-score-row">
            <span className="min-w-0 flex-1 font-medium">{s.displayName}</span>
            <Input
              className="w-28"
              aria-label={t("scoreOf", { name: s.displayName })}
              aria-invalid={problems[s.studentId] ? true : undefined}
              value={drafts[s.studentId] ?? scoreText(results.get(s.studentId))}
              disabled={!editable}
              onChange={(e) => setDrafts((prev) => ({ ...prev, [s.studentId]: e.target.value }))}
            />
            {problems[s.studentId] ? (
              <p role="alert" className="w-full text-sm font-medium text-destructive">
                {problems[s.studentId]}
              </p>
            ) : null}
          </li>
        ))}
      </ul>
      {error ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
      {editable ? (
        <Button type="submit" className="self-start" disabled={save.isPending || (entries.length === 0 && invalid.length === 0)} data-testid="gradebook-save-scores">
          {t("saveScores")}
        </Button>
      ) : null}
    </form>
  );
}

/** One mark per group, adjustable per member (group work): the API carries it to every member's score. */
function GroupScores({ assignment }: { assignment: Assignment }) {
  const t = useTranslations("school.assignments.gradebook");
  const { school } = useSchool();
  const groups = useQuery({ queryKey: ak.groups(school.id, assignment.id), queryFn: () => fetchGroups(school.id, assignment.id), ...base, refetchOnWindowFocus: false });
  if (groups.isPending) return <LoadingRows rows={3} />;
  if (groups.isError) return <ErrorNotice message={errorMessage(groups.error, t("failed"))} onRetry={() => void groups.refetch()} />;
  const markable = assignment.status === "PUBLISHED" || assignment.status === "CLOSED";
  return (
    <div className="flex flex-col gap-3">
      <h3 className="text-lg font-bold">{t("groupScores")}</h3>
      {groups.data.length === 0 ? (
        <EmptyNotice icon={BookOpenCheckIcon}>{t("noGroups")}</EmptyNotice>
      ) : !markable ? (
        <p className="text-sm text-muted-foreground">{t("groupsLater")}</p>
      ) : (
        groups.data.map((group) => <GroupScore key={group.id} assignmentId={assignment.id} group={group} />)
      )}
    </div>
  );
}

function GroupScore({ assignmentId, group }: { assignmentId: string; group: AssignmentGroup }) {
  const t = useTranslations("school.assignments.gradebook");
  const { school } = useSchool();
  const refresh = useRefresh();
  const [state, setState] = useState(() => groupMarkForm(group));
  const [error, setError] = useState<string | null>(null);
  const save = useMutation({
    gcTime: 0,
    mutationFn: async (action: "save" | "remove") => {
      if (action === "remove") return deleteGroupMark(school.id, assignmentId, group.id);
      const body = groupMarkBody(state, group.members);
      if (!body) throw new Error("invalid");
      await putGroupMark(school.id, assignmentId, group.id, body);
    },
    onSuccess: async (_data, action) => {
      if (action === "remove") setState({ score: "", adjustments: {} });
      await refresh();
      toast.success(t("scoresSaved"));
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });
  const run = (action: "save" | "remove") => {
    setError(null);
    if (action === "save" && !groupMarkBody(state, group.members)) {
      setError(t("scoreInvalid"));
      return;
    }
    save.mutate(action);
  };

  return (
    <fieldset className="flex flex-col gap-3 rounded-xl border p-3" data-testid="gradebook-group">
      <legend className="px-1 font-semibold">{group.name}</legend>
      <FormField label={t("groupScore")}>
        {(props) => <Input {...props} className="w-28" inputMode="decimal" value={state.score} onChange={(e) => setState((prev) => ({ ...prev, score: e.target.value }))} />}
      </FormField>
      <ul className="flex flex-col gap-2">
        {group.members.map((m) => (
          <li key={m.studentId} className="flex flex-wrap items-center gap-3">
            <span className="min-w-0 flex-1">{m.displayName}</span>
            <Input
              className="w-28"
              inputMode="decimal"
              aria-label={t("ownScoreOf", { name: m.displayName ?? "" })}
              placeholder={state.score}
              value={state.adjustments[m.studentId] ?? ""}
              onChange={(e) => setState((prev) => ({ ...prev, adjustments: { ...prev.adjustments, [m.studentId]: e.target.value } }))}
            />
          </li>
        ))}
      </ul>
      {error ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
      <div className="flex flex-wrap gap-2">
        <Button type="button" disabled={save.isPending || !state.score.trim()} onClick={() => run("save")}>
          {t("saveScores")}
        </Button>
        {group.mark ? (
          <Button type="button" variant="outline" disabled={save.isPending} onClick={() => run("remove")}>
            {t("removeMark")}
          </Button>
        ) : null}
      </div>
    </fieldset>
  );
}
