"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArchiveIcon, ArrowLeftIcon, CheckCheckIcon, ClipboardListIcon, ClockIcon, PencilIcon, PlayIcon, RotateCcwIcon, SendIcon, Trash2Icon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { ak, ASSIGNMENTS_GC_MS, deleteAssignment, markStudent, moveAssignment, publishAssignment, unmarkStudent, type StatusMove } from "@/lib/assignments/queries";
import type { ExtensionTarget } from "@/lib/assignments/extension";
import type { Assignment, MarkStatus, RosterEntry } from "@/lib/assignments/types";
import { assignmentActions, isFeatureOff, isNothingHere, rosterActions, rosterState, summarizeRoster } from "@/lib/assignments/view";
import { gk } from "@/lib/grading/queries";
import { fetchClass, sk } from "@/lib/school/queries";
import { AttemptBadge, StatusBadge } from "./badges";
import { AssignmentFormDialog } from "./assignment-form";
import { ExtensionDialog } from "./extension-dialog";
import { ExtensionsSection } from "./extensions-section";
import { FilesView } from "./files-view";
import { GradebookSection } from "./gradebook";
import { GroupsSection } from "./groups-section";
import { ObjectiveList } from "./objectives";
import { ReviewDialog } from "./review-dialog";
import { useAssignment, useAssignmentTranslation, useRoster } from "./use-assignments";
import { Notice } from "@/components/ui/notice";
import { TranslateControl, TranslationFade } from "@/components/translation/translate-control";

/**
 * A teacher's page for one assignment (inside the workspace): what was set, the buttons the API allows (`capabilities`), and,
 * for the teachers who review it, who has handed in what, with the review. Student names and work live only in memory.
 */
export function TeacherAssignment({ assignmentId }: { assignmentId: string }) {
  const t = useTranslations("school.assignments");
  const { school } = useSchool();
  const query = useAssignment(school.id, assignmentId);

  if (query.isPending) return <div className={pageContainerClass("wide")}><LoadingRows rows={4} /></div>;
  if (query.isError) {
    return (
      <div className={pageContainerClass("wide")}>
        {isNothingHere(query.error) ? (
          <EmptyNotice icon={ClipboardListIcon}>{t("nothingHere")}</EmptyNotice>
        ) : isFeatureOff(query.error) ? (
          <EmptyNotice icon={ClipboardListIcon}>{t("off")}</EmptyNotice>
        ) : (
          <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
        )}
      </div>
    );
  }
  return <Page assignment={query.data} />;
}

function Page({ assignment }: { assignment: Assignment }) {
  const t = useTranslations("school.assignments");
  const { school } = useSchool();
  const format = useFormatInstant(school.timezone);
  const queryClient = useQueryClient();
  const router = useRouter();
  const actions = assignmentActions(assignment);
  const translation = useAssignmentTranslation(assignment);
  const shown = translation.shown;
  const [editing, setEditing] = useState(false);
  // Open for one student or group, or ("pick") with the teacher choosing one.
  const [extending, setExtending] = useState<ExtensionTarget | "pick" | null>(null);
  // Individual deadlines need the assignment's own and are not changed once it is archived (`canEdit` is false then).
  const canExtend = actions.edit && !!assignment.dueAt;
  const [confirm, setConfirm] = useState<"delete" | "archive" | "close" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const cls = useQuery({ queryKey: sk.classOne(school.id, assignment.classId), queryFn: () => fetchClass(school.id, assignment.classId), staleTime: 60_000, gcTime: ASSIGNMENTS_GC_MS });

  const refresh = () => queryClient.invalidateQueries({ queryKey: ak.all });
  const move = useMutation({
    gcTime: 0,
    mutationFn: (kind: StatusMove | "publish") => (kind === "publish" ? publishAssignment(school.id, assignment.id) : moveAssignment(school.id, assignment.id, kind)),
    onSuccess: async (_data, kind) => {
      await refresh();
      toast.success(t(`done.${kind}`));
      setConfirm(null);
    },
    onError: (e) => setError(errorMessage(e, t("actionFailed"))),
  });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deleteAssignment(school.id, assignment.id),
    onSuccess: async () => {
      await refresh();
      toast.success(t("done.delete"));
      router.push(`/s/${encodeURIComponent(school.slug)}/classes/${assignment.classId}?tab=assignments`);
    },
    onError: (e) => setError(errorMessage(e, t("actionFailed"))),
  });

  const run = (kind: StatusMove | "publish") => {
    setError(null);
    move.mutate(kind);
  };

  return (
    <div className={pageContainerClass("wide")} data-testid="teacher-assignment">
      <Link href={`/s/${encodeURIComponent(school.slug)}/classes/${assignment.classId}?tab=assignments`} className="inline-flex min-h-11 items-center gap-2 self-start text-sm font-medium text-brand hover:underline">
        <ArrowLeftIcon className="size-4" aria-hidden />
        {t("backToClass", { name: assignment.className ?? "" })}
      </Link>
      <PageHeader
        icon={ClipboardListIcon}
        title={shown?.title ?? assignment.title}
        description={[t(`types.${assignment.assignmentType}`), assignment.subjectName, assignment.className].filter(Boolean).join(" · ")}
        actions={
          <>
            {actions.edit ? (
              <Button type="button" variant="outline" onClick={() => setEditing(true)} data-testid="assignment-edit">
                <PencilIcon aria-hidden />
                {t("actions.edit")}
              </Button>
            ) : null}
            {actions.publish ? (
              <Button type="button" onClick={() => run("publish")} disabled={move.isPending} data-testid="assignment-publish">
                <SendIcon aria-hidden />
                {t("actions.publish")}
              </Button>
            ) : null}
            {actions.close ? (
              <Button type="button" variant="outline" onClick={() => setConfirm("close")} disabled={move.isPending} data-testid="assignment-close">
                <ClockIcon aria-hidden />
                {t("actions.close")}
              </Button>
            ) : null}
            {actions.reopen ? (
              <Button type="button" variant="outline" onClick={() => run("reopen")} disabled={move.isPending} data-testid="assignment-reopen">
                <PlayIcon aria-hidden />
                {t("actions.reopen")}
              </Button>
            ) : null}
            {actions.archive ? (
              <Button type="button" variant="outline" onClick={() => setConfirm("archive")} disabled={move.isPending} data-testid="assignment-archive">
                <ArchiveIcon aria-hidden />
                {t("actions.archive")}
              </Button>
            ) : null}
            {actions.remove ? (
              <Button type="button" variant="outline" onClick={() => setConfirm("delete")} disabled={remove.isPending} data-testid="assignment-delete">
                <Trash2Icon aria-hidden />
                {t("actions.delete")}
              </Button>
            ) : null}
          </>
        }
      />
      {error && !confirm ? (
        <Notice tone="danger" role="alert">
          {error}
        </Notice>
      ) : null}

      <section aria-label={t("detail.about")} className="flex flex-col gap-4 rounded-lg border bg-card p-5">
        <div className="flex flex-wrap items-center gap-2">
          <StatusBadge status={assignment.status} />
          {assignment.groupWork ? <Badge variant="secondary">{t("detail.groupWork")}</Badge> : null}
        </div>
        <dl className="grid gap-x-6 gap-y-3 text-sm sm:grid-cols-2 lg:grid-cols-3">
          <Fact label={t("detail.due")} value={assignment.dueAt ? format(assignment.dueAt) : t("card.noDue")} />
          {assignment.publishAt && assignment.status === "SCHEDULED" ? <Fact label={t("detail.publishAt")} value={format(assignment.publishAt)} /> : null}
          <Fact label={t("detail.late")} value={assignment.allowLate ? (assignment.lateUntil ? t("detail.lateUntil", { when: format(assignment.lateUntil) }) : t("detail.lateAllowed")) : t("detail.lateNot")} />
          <Fact label={t("detail.attempts")} value={String(assignment.maxAttempts)} />
          <Fact label={t("detail.audience")} value={assignment.assignedToAll ? t("card.wholeClass") : t("card.someStudents", { count: assignment.targetStudentIds?.length ?? 0 })} />
          <Fact label={t("detail.accepts")} value={assignment.submissionTypes.map((type) => t(`submissionTypes.${type}`)).join(", ")} />
        </dl>
        {assignment.instructions ? (
          <div className="flex flex-col gap-1">
            <h2 className="text-heading">{t("detail.instructions")}</h2>
            <TranslationFade translation={translation}>
              <p className="whitespace-pre-wrap" lang={shown?.targetLanguage} data-testid="assignment-instructions-text">
                {shown?.body ?? assignment.instructions}
              </p>
            </TranslationFade>
          </div>
        ) : null}
        <TranslateControl translation={translation} caution />
        <FilesView files={assignment.files} label={t("detail.files")} />
      </section>

      <ObjectiveList schoolId={school.id} assignmentId={assignment.id} canEdit={actions.edit} />

      {/* `groupMaxSize` is sent only to the teachers who review a group assignment. */}
      {assignment.groupWork ? (
        assignment.groupMaxSize !== undefined ? (
          <GroupsSection schoolId={school.id} timeZone={school.timezone} assignment={assignment} onExtend={setExtending} />
        ) : null
      ) : actions.review ? (
        <RosterSection assignment={assignment} onExtend={canExtend ? (studentId) => setExtending({ studentId }) : undefined} />
      ) : null}
      {canExtend ? (
        <ExtensionsSection schoolId={school.id} timeZone={school.timezone} assignment={assignment} onExtend={(target) => setExtending(target ?? "pick")} />
      ) : null}
      {extending ? (
        <ExtensionDialog schoolId={school.id} timeZone={school.timezone} assignment={assignment} initial={extending === "pick" ? undefined : extending} onClose={() => setExtending(null)} />
      ) : null}
      {actions.review ? <GradebookSection assignment={assignment} cls={cls.data} /> : null}

      {editing ? (
        <AssignmentFormDialog schoolId={school.id} timeZone={school.timezone} mode={{ kind: "edit", assignment }} subjectIds={cls.data?.subjectIds ?? []} onClose={() => setEditing(false)} />
      ) : null}
      {confirm === "delete" ? (
        <ConfirmDialog title={t("confirm.deleteTitle")} description={t("confirm.deleteBody")} confirmLabel={t("actions.delete")} pending={remove.isPending} error={error} onConfirm={() => { setError(null); remove.mutate(); }} onClose={() => { setConfirm(null); setError(null); }} />
      ) : null}
      {confirm === "archive" ? (
        <ConfirmDialog title={t("confirm.archiveTitle")} description={t("confirm.archiveBody")} confirmLabel={t("actions.archive")} pending={move.isPending} error={error} onConfirm={() => run("archive")} onClose={() => { setConfirm(null); setError(null); }} />
      ) : null}
      {confirm === "close" ? (
        <ConfirmDialog title={t("confirm.closeTitle")} description={t("confirm.closeBody")} confirmLabel={t("actions.close")} destructive={false} pending={move.isPending} error={error} onConfirm={() => run("close")} onClose={() => { setConfirm(null); setError(null); }} />
      ) : null}
    </div>
  );
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex flex-col gap-0.5">
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="font-medium">{value}</dd>
    </div>
  );
}

/** The addressed students with their latest handed-in attempt. Review, MISSING and EXCUSED marks follow the attempt's own flags. */
function RosterSection({ assignment, onExtend }: { assignment: Assignment; onExtend?: (studentId: string) => void }) {
  const t = useTranslations("school.assignments.roster");
  const { school } = useSchool();
  const format = useFormatInstant(school.timezone);
  const { query, entries } = useRoster(school.id, assignment.id, true);
  const [reviewing, setReviewing] = useState<string | null>(null);
  const summary = summarizeRoster(entries);
  const open = entries.find((e) => e.studentId === reviewing);

  return (
    <section aria-labelledby="assignment-roster-title" className="flex flex-col gap-4" data-testid="assignment-roster">
      <h2 id="assignment-roster-title" className="text-title2">
        {t("title")}
      </h2>
      {query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : entries.length === 0 ? (
        <EmptyNotice icon={UsersIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <>
          <div className="grid grid-cols-2 gap-3 lg:grid-cols-4" data-testid="assignment-summary">
            <StatTile icon={UsersIcon} tone="sky" value={summary.total} label={t("summary.total")} testId="summary-total" />
            <StatTile icon={CheckCheckIcon} tone="meadow" value={summary.handedIn} label={t("summary.handedIn")} testId="summary-handed-in" />
            <StatTile icon={SendIcon} tone="grape" value={summary.toReview} label={t("summary.toReview")} testId="summary-to-review" />
            <StatTile icon={ClockIcon} tone="sunshine" value={summary.notStarted} label={t("summary.notStarted")} testId="summary-not-started" />
          </div>
          <ul className="flex flex-col gap-2">
            {entries.map((entry) => (
              <RosterRow key={entry.studentId} entry={entry} assignmentId={assignment.id} format={format} onReview={() => setReviewing(entry.studentId)} onExtend={onExtend ? () => onExtend(entry.studentId) : undefined} />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </>
      )}
      {open?.latest ? (
        <ReviewDialog schoolId={school.id} assignmentId={assignment.id} name={open.displayName} attempt={open.latest} timeZone={school.timezone} onClose={() => setReviewing(null)} />
      ) : null}
    </section>
  );
}

function RosterRow({
  entry,
  assignmentId,
  format,
  onReview,
  onExtend,
}: {
  entry: RosterEntry;
  assignmentId: string;
  format: (instant: string) => string;
  onReview: () => void;
  onExtend?: () => void;
}) {
  const t = useTranslations("school.assignments.roster");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const actions = rosterActions(entry);
  const [error, setError] = useState<string | null>(null);
  const mark = useMutation({
    gcTime: 0,
    mutationFn: async (status: MarkStatus | "UNMARK") => {
      if (status === "UNMARK") await unmarkStudent(school.id, assignmentId, entry.studentId);
      else await markStudent(school.id, assignmentId, entry.studentId, status);
    },
    onSuccess: async () => {
      setError(null);
      await queryClient.invalidateQueries({ queryKey: ak.roster(school.id, assignmentId) });
      await queryClient.invalidateQueries({ queryKey: ak.scores(school.id, assignmentId) });
      await queryClient.invalidateQueries({ queryKey: gk.all });
    },
    onError: (e) => setError(errorMessage(e, t("markFailed"))),
  });
  const state = rosterState(entry);

  return (
    <li className="flex flex-col gap-2 rounded-lg border bg-card p-3" data-testid="assignment-roster-row" data-state={state}>
      <div className="flex flex-wrap items-center gap-3">
        <span className="min-w-0 flex-1 font-medium">{entry.displayName ?? t("student")}</span>
        <AttemptBadge latest={state === "NOT_STARTED" ? undefined : (entry.latest ?? { status: state })} />
        {entry.latest?.submittedAt ? <span className="text-sm text-muted-foreground">{t("handedInAt", { when: format(entry.latest.submittedAt) })}</span> : null}
        {actions.review ? (
          <Button type="button" size="sm" onClick={onReview} data-testid="assignment-review-open">
            {t("review")}
          </Button>
        ) : null}
        {onExtend ? (
          <Button type="button" size="sm" variant="outline" onClick={onExtend} data-testid="assignment-extend">
            {t("moreTime")}
          </Button>
        ) : null}
        {actions.mark ? (
          <>
            <Button type="button" size="sm" variant="outline" disabled={mark.isPending} onClick={() => mark.mutate("EXCUSED")} data-testid="assignment-mark-excused">
              {t("markExcused")}
            </Button>
            <Button type="button" size="sm" variant="outline" disabled={mark.isPending} onClick={() => mark.mutate("MISSING")} data-testid="assignment-mark-missing">
              {t("markMissing")}
            </Button>
          </>
        ) : null}
        {actions.unmark ? (
          <Button type="button" size="sm" variant="outline" disabled={mark.isPending} onClick={() => mark.mutate("UNMARK")} data-testid="assignment-unmark">
            <RotateCcwIcon aria-hidden />
            {t("unmark")}
          </Button>
        ) : null}
      </div>
      {error ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
    </li>
  );
}
