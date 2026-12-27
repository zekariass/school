"use client";

import { ArrowLeftIcon, CalendarClockIcon, ClipboardListIcon, MessageSquareTextIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { familyDeadline } from "@/lib/assignments/deadline";
import { groupOf } from "@/lib/assignments/groups";
import type { Assignment, AssignmentGroup, Submission } from "@/lib/assignments/types";
import { editableDraft, isFeatureOff, isNothingHere, latestFeedback, mayStartAttempt } from "@/lib/assignments/view";
import { AttemptBadge, DueBadge } from "./badges";
import { Contributions } from "./contributions";
import { FilesView } from "./files-view";
import { HandInEditor } from "./handin-form";
import { useAssignment, useAssignmentTranslation, useAttempts, useGroups } from "./use-assignments";
import { TranslateControl, TranslationFade } from "@/components/translation/translate-control";

/**
 * One assignment for a student, or for a guardian looking at a child's work: the instructions, the person's attempts with the
 * teacher's feedback, and the hand-in when the API allows one (`capabilities.canSubmit` on the assignment, the attempt's own
 * `capabilities` for a draft). All of it lives in memory only and is rendered as plain text.
 */
export function WorkAssignment({
  schoolId,
  assignmentId,
  studentId,
  forChild,
  backHref,
  backLabel,
}: {
  schoolId: string;
  assignmentId: string;
  studentId: string;
  forChild: boolean;
  backHref: string;
  backLabel: string;
}) {
  const t = useTranslations("school.assignments");
  const assignment = useAssignment(schoolId, assignmentId);
  const attempts = useAttempts(schoolId, assignmentId, studentId);
  const groupWork = !!assignment.data?.groupWork;
  const groups = useGroups(schoolId, assignmentId, groupWork);
  const group = groupOf(groups.data, studentId);

  return (
    <div className="flex flex-col gap-6" data-testid="work-assignment">
      <Link href={backHref} className="inline-flex min-h-11 items-center gap-2 self-start text-sm font-medium text-brand hover:underline">
        <ArrowLeftIcon className="size-4" aria-hidden />
        {backLabel}
      </Link>
      {assignment.isPending ? (
        <LoadingRows rows={4} />
      ) : assignment.isError ? (
        isNothingHere(assignment.error) ? (
          <EmptyNotice icon={ClipboardListIcon}>{t("nothingHere")}</EmptyNotice>
        ) : isFeatureOff(assignment.error) ? (
          <EmptyNotice icon={ClipboardListIcon}>{t("off")}</EmptyNotice>
        ) : (
          <ErrorNotice message={errorMessage(assignment.error, t("loadFailed"))} onRetry={() => void assignment.refetch()} />
        )
      ) : (
        <>
          <Details assignment={assignment.data} latest={attempts.data?.[attempts.data.length - 1]} studentId={studentId} />
          {groupWork && groups.isSuccess ? <MyGroup group={group} forChild={forChild} /> : null}
          {groupWork && groups.isError ? <ErrorNotice message={errorMessage(groups.error, t("groups.loadFailed"))} onRetry={() => void groups.refetch()} /> : null}
          {attempts.isPending || (groupWork && groups.isPending) ? (
            <LoadingRows rows={2} />
          ) : attempts.isError ? (
            <ErrorNotice message={errorMessage(attempts.error, t("attemptsFailed"))} onRetry={() => void attempts.refetch()} />
          ) : (
            <Work schoolId={schoolId} assignment={assignment.data} attempts={attempts.data} studentId={studentId} forChild={forChild} groupId={group?.id} />
          )}
        </>
      )}
    </div>
  );
}

/** The group the person (or the child) is in, as the API shows it: a student sees the names, a guardian only their child. */
function MyGroup({ group, forChild }: { group: AssignmentGroup | undefined; forChild: boolean }) {
  const t = useTranslations("school.assignments.myGroup");
  return (
    <section aria-labelledby="work-group-title" className="flex flex-col gap-1 rounded-lg border bg-card p-5" data-testid="work-my-group">
      <h2 id="work-group-title" className="flex items-center gap-2 text-heading">
        <UsersIcon className="size-5 text-brand" aria-hidden />
        {group ? t("title", { name: group.name }) : t("none")}
      </h2>
      {group && !forChild ? <p className="text-sm">{group.members.map((m) => m.displayName ?? t("someone")).join(", ")}</p> : null}
      <p className="text-sm text-muted-foreground">{forChild ? t("guardianNote") : group ? t("sharedNote") : t("noneNote")}</p>
    </section>
  );
}

function Details({ assignment, latest, studentId }: { assignment: Assignment; latest: Submission | undefined; studentId: string }) {
  const t = useTranslations("school.assignments");
  const format = useFormatInstant();
  // The child's own deadline (with an extension applied), never the assignment's.
  const deadline = familyDeadline(assignment, studentId);
  const translation = useAssignmentTranslation(assignment);
  const shown = translation.shown;
  return (
    <header className="flex flex-col gap-3 rounded-lg border bg-card p-5">
      <div className="flex flex-wrap items-center gap-2">
        <AttemptBadge latest={latest} />
        <DueBadge dueAt={deadline?.dueAt} />
        {!assignment.acceptingSubmissions && assignment.status === "CLOSED" ? <span className="text-sm font-medium text-muted-foreground">{t("detail.closedNote")}</span> : null}
      </div>
      <TranslationFade translation={translation}>
        <h1 className="text-title1" lang={shown?.targetLanguage} data-testid="work-title">
          {shown?.title ?? assignment.title}
        </h1>
      </TranslationFade>
      <p className="text-sm text-muted-foreground">{[t(`types.${assignment.assignmentType}`), assignment.subjectName, assignment.className].filter(Boolean).join(" · ")}</p>
      {deadline ? (
        <>
          <p className="inline-flex items-center gap-1.5 text-sm" data-testid="work-due">
            <CalendarClockIcon className="size-4" aria-hidden />
            {deadline.dueAt ? t("card.due", { when: format(deadline.dueAt) }) : t("card.noDue")}
          </p>
          {deadline.extended ? <p className="text-sm font-medium text-brand">{t("work.moreTime")}</p> : null}
          <p className="text-sm text-muted-foreground">
            {`${t("detail.late")}: `}
            {assignment.allowLate ? (deadline.lateUntil ? t("detail.lateUntil", { when: format(deadline.lateUntil) }) : t("detail.lateAllowed")) : t("detail.lateNot")}
          </p>
        </>
      ) : null}
      {assignment.instructions ? (
        <TranslationFade translation={translation}>
          <p className="whitespace-pre-wrap" lang={shown?.targetLanguage} data-testid="work-instructions">
            {shown?.body ?? assignment.instructions}
          </p>
        </TranslationFade>
      ) : null}
      <TranslateControl translation={translation} caution />
      <FilesView files={assignment.files} label={t("detail.files")} />
    </header>
  );
}

function Work({
  schoolId,
  assignment,
  attempts,
  studentId,
  forChild,
  groupId,
}: {
  schoolId: string;
  assignment: Assignment;
  attempts: Submission[];
  studentId: string;
  forChild: boolean;
  groupId: string | undefined;
}) {
  const t = useTranslations("school.assignments");
  const draft = editableDraft(attempts);
  const handed = attempts.filter((a) => a.status !== "DRAFT");
  const feedback = latestFeedback(attempts);
  const canStart = mayStartAttempt(assignment, attempts);

  return (
    <div className="flex flex-col gap-6">
      {feedback ? (
        <section aria-labelledby="work-feedback-title" className="flex flex-col gap-2 rounded-lg border border-primary/30 bg-accent/40 p-5" data-testid="work-feedback">
          <h2 id="work-feedback-title" className="flex items-center gap-2 text-heading">
            <MessageSquareTextIcon className="size-5 text-brand" aria-hidden />
            {t("work.feedback")}
          </h2>
          <p className="whitespace-pre-wrap">{feedback.feedback}</p>
          {feedback.status === "RESUBMIT_REQUESTED" ? <p className="text-sm font-medium">{t("work.resubmitAsked")}</p> : null}
        </section>
      ) : null}

      {draft || canStart ? (
        // In group work a teammate's draft must not remount the form and throw away what is being typed.
        <HandInEditor key={assignment.groupWork ? "group" : (draft?.id ?? "new")} schoolId={schoolId} assignment={assignment} studentId={studentId} forChild={forChild} draft={draft} groupId={groupId} />
      ) : null}
      {!draft && !canStart && handed.length === 0 ? <EmptyNotice icon={ClipboardListIcon}>{t(assignment.acceptingSubmissions ? "work.nothingYet" : "work.cannotHandIn")}</EmptyNotice> : null}

      {handed.length > 0 ? (
        <section aria-labelledby="work-attempts-title" className="flex flex-col gap-3">
          <h2 id="work-attempts-title" className="text-heading">
            {t("work.attempts")}
          </h2>
          <ul className="flex flex-col gap-3">
            {[...handed].reverse().map((attempt) => (
              <AttemptCard key={attempt.id} attempt={attempt} />
            ))}
          </ul>
        </section>
      ) : null}
    </div>
  );
}

function AttemptCard({ attempt }: { attempt: Submission }) {
  const t = useTranslations("school.assignments");
  const format = useFormatInstant();
  return (
    <li className="flex flex-col gap-2 rounded-lg border bg-card p-4" data-testid="work-attempt" data-status={attempt.status}>
      <div className="flex flex-wrap items-center gap-2">
        <AttemptBadge latest={attempt} />
        <span className="text-sm text-muted-foreground">{t("work.attempt", { number: attempt.attemptNumber ?? 1 })}</span>
        {attempt.submittedAt ? <span className="text-sm text-muted-foreground">{t("work.handedInAt", { when: format(attempt.submittedAt) })}</span> : null}
        {attempt.submittedByRole === "GUARDIAN" ? <span className="text-sm text-muted-foreground">{t("work.byGuardian")}</span> : null}
      </div>
      {attempt.textContent ? <p className="max-h-72 overflow-y-auto whitespace-pre-wrap rounded-lg bg-muted/40 p-3 text-sm">{attempt.textContent}</p> : null}
      <FilesView files={attempt.files} label={t("work.files")} />
      <Contributions items={attempt.contributions} format={format} />
    </li>
  );
}
