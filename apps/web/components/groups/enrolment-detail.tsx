"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CircleCheckIcon, EyeIcon, FlagIcon, InfoIcon, UsersIcon, VideoIcon, VideoOffIcon, XCircleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useDataSaver } from "@/components/data-saver";
import { DocumentLink } from "@/components/document-link";
import { useAmount, useNow, useWhen } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { ReviewPanel } from "@/components/reviews/review-panel";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { scaleInterval } from "@/lib/data-saver";
import { GROUPS_GC_MS, GROUP_HOLD_POLL_MS, cancelEnrolment, disputeGroupSession, fetchEnrolment, gk } from "@/lib/groups/queries";
import {
  ENROLMENTS_HREF,
  groupClassHref,
  groupClassroomLink,
  isRefundedSession,
  refundTotals,
  sessionDisputeState,
  sessionJoinState,
  sessionProgress,
  sessionsNeedRefresh,
  type SessionDisputeState,
} from "@/lib/groups/rules";
import { GROUP_FAMILY_CANCEL_REASONS, type FamilyCancelReason, type GroupEnrolment, type GroupSession } from "@/lib/groups/types";
import { DISPUTE_NOTE_MAX, knownCancelCode } from "@/lib/lessons/rules";
import { DISPUTE_REASONS, type DisputeReason } from "@/lib/lessons/types";
import { EnrolmentChip, SessionChip, ZoneNote, useRhythm } from "./parts";
import { HoldExpired, PayEnrolmentPanel } from "./pay-enrolment";

/**
 * One enrolment of the family (`/tutoring/group-enrolments/{enrolmentId}`, also where the notifications lead): the class, the child
 * (first name), the weekly time in the person's zone, the pay step with the hold's countdown while it is held, every session with
 * Join from ten minutes before (a seat in a **host-centred** room: the learner sees and hears only the tutor), Cancel with the
 * refund it would bring (the API's rule: the sessions starting at least 24 hours later come back), what was refunded and why.
 * The page reads the enrolment again every half minute only while a hold runs or a join window is about to open.
 */
export function EnrolmentDetail({ enrolmentId, now: nowOverride }: { enrolmentId: string; now?: number }) {
  return <TutoringArea>{() => <Detail enrolmentId={enrolmentId} {...(nowOverride !== undefined ? { now: nowOverride } : {})} />}</TutoringArea>;
}

function Detail({ enrolmentId, now: nowOverride }: { enrolmentId: string; now?: number }) {
  const t = useTranslations("groupClasses.enrolment");
  const problemText = useProblemText();
  const { saver } = useDataSaver();
  const now = useNow(15_000, true, nowOverride);
  const query = useQuery({
    queryKey: gk.enrolment(enrolmentId),
    queryFn: () => fetchEnrolment(enrolmentId),
    gcTime: GROUPS_GC_MS,
    staleTime: 0,
    refetchOnWindowFocus: false,
    retry: false,
    refetchInterval: (state) => (state.state.data?.status === "HELD" || (state.state.data && sessionsNeedRefresh(state.state.data.sessions, Date.now())) ? scaleInterval(GROUP_HOLD_POLL_MS, saver) : false),
  });
  if (query.error instanceof ApiRequestError && query.error.status === 404) return <NothingHere />;
  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-6" data-testid="group-enrolment">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href={ENROLMENTS_HREF}>
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.data ? <EnrolmentBody enrolment={query.data} now={now} /> : null}
    </div>
  );
}

export function EnrolmentBody({ enrolment, now }: { enrolment: GroupEnrolment; now: number }) {
  const t = useTranslations("groupClasses.enrolment");
  const status = enrolment.status;
  const id = enrolment.id ?? "";
  const refunds = refundTotals(enrolment.refunds);
  const paid = status === "CONFIRMED" || status === "COMPLETED";
  const [reporting, setReporting] = useState(false);

  return (
    <>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <h1 className="text-2xl font-bold break-words">{enrolment.classTitle}</h1>
        <EnrolmentChip status={status} />
      </div>
      {status === "CONFIRMED" ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl bg-accent p-4 text-sm font-medium text-accent-foreground" data-testid="enrolment-booked">
          <CircleCheckIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
          {t("booked")}
        </p>
      ) : null}

      <Summary enrolment={enrolment} />

      {status === "HELD" ? <PayEnrolmentPanel enrolment={enrolment} now={now} /> : null}
      {status === "EXPIRED" ? <HoldExpired classId={enrolment.classId} /> : null}

      {(enrolment.sessions ?? []).length > 0 && status !== "HELD" && status !== "EXPIRED" ? <Sessions enrolment={enrolment} now={now} /> : null}

      {paid ? (
        <section className="flex flex-col gap-3 rounded-3xl border bg-card p-5" aria-label={t("actions")} data-testid="enrolment-actions">
          <p className="flex items-start gap-2 text-sm text-muted-foreground" data-testid="room-note">
            <EyeIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t("hostOnly")}
          </p>
          <p className="flex items-start gap-2 text-sm text-muted-foreground">
            <VideoOffIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t("notRecorded")}
          </p>
          {enrolment.capabilities?.canCancel ? <CancelEnrolment id={id} refundMinor={enrolment.capabilities.refundIfCancelledNowMinor} currency={enrolment.currencyCode} /> : null}
        </section>
      ) : null}

      {/* M50: absent while reviews are off in the country; otherwise "Rate this class" once it is completed and the family's own review. */}
      <ReviewPanel source={{ kind: "enrolment", id }} state={enrolment.review} />

      {status === "CANCELLED" || status === "REFUNDED" ? <Cancelled enrolment={enrolment} /> : null}
      {refunds.owed + refunds.approved + refunds.returned > 0 ? <RefundLines enrolment={enrolment} totals={refunds} /> : null}

      <div className="flex flex-wrap items-center gap-2">
        {enrolment.classId ? (
          <Button asChild variant="outline" className="min-h-11">
            <Link href={groupClassHref(enrolment.classId)}>{t("viewClass")}</Link>
          </Button>
        ) : null}
        {paid && enrolment.tutor?.id ? (
          <Button type="button" variant="ghost" className="min-h-11" onClick={() => setReporting(true)} data-testid="report-group">
            <FlagIcon aria-hidden />
            {t("report")}
          </Button>
        ) : null}
      </div>
      {reporting && enrolment.tutor?.id ? <ReportDialog target={{ type: "TUTOR_PROFILE", id: enrolment.tutor.id }} platform onClose={() => setReporting(false)} /> : null}
    </>
  );
}

/** Who, what, when (in the person's zone, named), how many classes and what was paid. */
function Summary({ enrolment }: { enrolment: GroupEnrolment }) {
  const t = useTranslations("groupClasses.enrolment");
  const amount = useAmount();
  const when = useWhen();
  const rhythm = useRhythm();
  const first = [...(enrolment.sessions ?? [])].sort((a, b) => Date.parse(a.startsAt ?? "") - Date.parse(b.startsAt ?? ""))[0];
  const minutes = first?.startsAt && first.endsAt ? Math.round((Date.parse(first.endsAt) - Date.parse(first.startsAt)) / 60_000) : undefined;
  const progress = sessionProgress(enrolment.sessions);
  return (
    <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[10rem_1fr]" data-testid="enrolment-summary">
      <dt className="text-muted-foreground">{t("learner")}</dt>
      <dd className="font-semibold break-words" data-testid="enrolment-learner">
        {enrolment.learner?.firstName}
      </dd>
      <dt className="text-muted-foreground">{t("tutor")}</dt>
      <dd className="font-semibold break-words">{enrolment.tutor?.displayName}</dd>
      {first?.startsAt ? (
        <>
          <dt className="text-muted-foreground">{t("weekly")}</dt>
          <dd data-testid="enrolment-weekly">
            <p className="font-semibold">{rhythm.line({ firstSessionAt: first.startsAt }, minutes)}</p>
            <p className="text-muted-foreground">{t("firstClass", { date: when.day(first.startsAt) })}</p>
            <ZoneNote at={first.startsAt} classZone={enrolment.timeZone} />
          </dd>
        </>
      ) : null}
      <dt className="text-muted-foreground">{t("classes")}</dt>
      <dd>{enrolment.status === "CONFIRMED" || enrolment.status === "COMPLETED" ? t("progress", { done: progress.done, total: progress.total }) : t("sessionsCount", { count: (enrolment.sessions ?? []).length })}</dd>
      <dt className="text-muted-foreground">{t("amount")}</dt>
      <dd className="font-semibold tabular-nums">{amount(enrolment.amountMinor, enrolment.currencyCode)}</dd>
    </dl>
  );
}

/** Every session: its day and time, its state, and Join (and Watch) while it is open. */
function Sessions({ enrolment, now }: { enrolment: GroupEnrolment; now: number }) {
  const t = useTranslations("groupClasses.enrolment");
  const sessions = [...(enrolment.sessions ?? [])].sort((a, b) => (a.seq ?? 0) - (b.seq ?? 0));
  return (
    <section aria-labelledby="group-sessions" className="flex flex-col gap-3">
      <h2 id="group-sessions" className="text-lg font-semibold">
        {t("sessions")}
      </h2>
      <ol className="flex flex-col gap-2" data-testid="group-sessions">
        {sessions.map((session) => (
          <SessionRow key={session.id} enrolmentId={enrolment.id ?? ""} session={session} now={now} />
        ))}
      </ol>
    </section>
  );
}

function SessionRow({ enrolmentId, session, now }: { enrolmentId: string; session: GroupSession; now: number }) {
  const t = useTranslations("groupClasses.enrolment");
  const when = useWhen();
  const state = sessionJoinState(session, now);
  const dispute = sessionDisputeState(session);
  return (
    <li className="flex flex-col gap-2 rounded-2xl border bg-card p-4" data-testid="group-session" data-status={session.status} data-join={state} data-dispute={dispute}>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="min-w-0">
          <p className="font-semibold">{t("sessionNumber", { number: session.seq ?? 0 })}</p>
          <p className="text-sm text-muted-foreground">{when.range(session.startsAt, session.endsAt)}</p>
        </div>
        <div className="flex items-center gap-2">
          {isRefundedSession(session) && session.status === "SCHEDULED" ? <span className="text-xs font-semibold text-muted-foreground">{t("notPaid")}</span> : null}
          {session.refunded && session.status === "COMPLETED" ? (
            <span className="text-xs font-semibold text-muted-foreground" data-testid="session-refunded">
              {t("refundedSession")}
            </span>
          ) : null}
          <SessionChip status={session.status} />
        </div>
      </div>
      {state !== "closed" ? <SessionJoin session={session} state={state} /> : null}
      {dispute !== "none" ? <DisputeLine state={dispute} /> : null}
      {session.canDispute && session.id ? <DisputeGroupSession enrolmentId={enrolmentId} sessionId={session.id} until={session.disputeUntil} /> : null}
    </li>
  );
}

/** Where the family's report of a session stands (the API's state and outcome; never the note, which only operations read). */
function DisputeLine({ state }: { state: Exclude<SessionDisputeState, "none"> }) {
  const t = useTranslations("groupClasses.dispute");
  return (
    <p className="flex items-start gap-2 rounded-xl bg-muted/60 p-3 text-sm" data-testid="session-dispute" data-state={state}>
      <FlagIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
      {state === "open" ? t("open") : state === "refunded" ? t("decidedRefunded") : t("decidedCompleted")}
    </p>
  );
}

/**
 * "Report a problem with this class": offered only where the API says `canDispute` (a held session the enrolment paid for, inside
 * the earnings hold, not reported before); a reason from the closed list and an optional note of at most 1,000 characters that only
 * platform operations read. The call is not idempotent (a repeat is 409), so a second press is stopped while it runs; what is typed
 * stays in the dialog's state and the API's refusals are shown in its words.
 */
function DisputeGroupSession({ enrolmentId, sessionId, until }: { enrolmentId: string; sessionId: string; until?: string | undefined }) {
  const t = useTranslations("groupClasses.dispute");
  const tr = useTranslations("lessons.reasons.dispute");
  const problemText = useProblemText();
  const client = useQueryClient();
  const when = useWhen();
  const [open, setOpen] = useState(false);
  const dispute = useMutation({
    gcTime: 0,
    mutationFn: (vars: { reasonCode: DisputeReason; note: string }) => disputeGroupSession(enrolmentId, sessionId, { reasonCode: vars.reasonCode, ...(vars.note ? { note: vars.note } : {}) }),
    onSuccess: async (fresh) => {
      // The answer is the enrolment as it is now: it replaces what is on the screen.
      client.setQueryData(gk.enrolment(enrolmentId), fresh);
      await client.invalidateQueries({ queryKey: gk.enrolmentsRoot });
      setOpen(false);
    },
  });
  return (
    <>
      <Button type="button" variant="ghost" className="min-h-11 self-start" onClick={() => setOpen(true)} data-testid="dispute-group-session">
        <FlagIcon aria-hidden />
        {t("button")}
      </Button>
      {open ? (
        <LessonReasonDialog
          title={t("title")}
          description={until ? t("body", { until: `${when.day(until)}, ${when.clock(until)}` }) : t("bodyNoDate")}
          confirmLabel={t("confirm")}
          reasonLabel={t("reason")}
          codes={DISPUTE_REASONS}
          codeText={(code) => tr(code)}
          noteMax={DISPUTE_NOTE_MAX}
          noteLabel={t("note")}
          pending={dispute.isPending}
          error={dispute.isError ? problemText(dispute.error, t("failed")) : null}
          onSubmit={(code, note) => dispute.mutate({ reasonCode: code, note })}
          onClose={() => {
            dispute.reset();
            setOpen(false);
          }}
        />
      ) : null}
    </>
  );
}

/** Join and Watch: plain links (whole document loads, so the classroom page gets its own CSP and Permissions-Policy) to the classroom, which asks for the seat itself. */
function SessionJoin({ session, state }: { session: GroupSession; state: "open" | "later" }) {
  const t = useTranslations("groupClasses.enrolment");
  const when = useWhen();
  const id = session.id ?? "";
  return (
    <div className="flex flex-col gap-2" data-testid="group-join-controls" data-state={state}>
      <div className="flex flex-wrap gap-2">
        {state === "open" ? (
          <Button asChild className="min-h-12" data-testid="group-join-now">
            <DocumentLink href={groupClassroomLink(id, "family")}>
              <VideoIcon aria-hidden />
              {t("join")}
            </DocumentLink>
          </Button>
        ) : (
          <Button type="button" className="min-h-12" disabled data-testid="group-join-later">
            <VideoIcon aria-hidden />
            {t("join")}
          </Button>
        )}
        {state === "open" ? (
          <Button asChild variant="outline" className="min-h-12" data-testid="group-watch-now">
            <DocumentLink href={groupClassroomLink(id, "watch")}>
              <UsersIcon aria-hidden />
              {t("watch")}
            </DocumentLink>
          </Button>
        ) : null}
      </div>
      {state === "later" && session.joinOpensAt ? <p className="text-sm text-muted-foreground">{t("opensAt", { when: `${when.clock(session.joinOpensAt)} (${when.day(session.joinOpensAt)})` })}</p> : null}
    </div>
  );
}

/** Cancel the enrolment with a reason from the family's closed list; the dialog says what would come back (the API's own figure). */
function CancelEnrolment({ id, refundMinor, currency }: { id: string; refundMinor: number | undefined; currency: string | undefined }) {
  const t = useTranslations("groupClasses.cancel");
  const tr = useTranslations("lessons.reasons.cancel");
  const problemText = useProblemText();
  const client = useQueryClient();
  const amount = useAmount();
  const [open, setOpen] = useState(false);
  const cancel = useMutation({
    gcTime: 0,
    mutationFn: (reason: FamilyCancelReason) => cancelEnrolment(id, reason),
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: gk.root });
      setOpen(false);
    },
  });
  return (
    <>
      <Button
        type="button"
        variant="outline"
        className="min-h-11 self-start"
        onClick={() => {
          // The figure in the dialog is what the API says now: ask again as it opens (the page may have been open for a while).
          void client.invalidateQueries({ queryKey: gk.enrolment(id) });
          setOpen(true);
        }}
        data-testid="cancel-enrolment"
      >
        <XCircleIcon aria-hidden />
        {t("button")}
      </Button>
      {open ? (
        <LessonReasonDialog
          title={t("title")}
          description={refundMinor !== undefined && refundMinor > 0 ? t("bodyRefund", { amount: amount(refundMinor, currency) }) : t("bodyNothing")}
          confirmLabel={t("confirm")}
          reasonLabel={t("reason")}
          codes={GROUP_FAMILY_CANCEL_REASONS}
          codeText={(code) => tr(code)}
          pending={cancel.isPending}
          error={cancel.isError ? problemText(cancel.error, t("failed")) : null}
          onSubmit={(code) => cancel.mutate(code)}
          onClose={() => {
            cancel.reset();
            setOpen(false);
          }}
        />
      ) : null}
    </>
  );
}

function Cancelled({ enrolment }: { enrolment: GroupEnrolment }) {
  const t = useTranslations("groupClasses.enrolment");
  const tr = useTranslations("lessons.reasons.cancel");
  const tb = useTranslations("lessons.cancelledBy");
  const when = useWhen();
  const c = enrolment.cancellation;
  const known = (["FAMILY", "TUTOR", "PLATFORM"] as const).find((role) => role === c?.byRole);
  return (
    <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" aria-label={t("cancelledTitle")} data-testid="enrolment-cancelled">
      <h2 className="text-lg font-semibold">{t("cancelledTitle")}</h2>
      {c ? (
        <>
          <p>
            {known ? tb(known) : t("cancelledGeneric")}
            {c.at ? ` · ${when.day(c.at)}, ${when.clock(c.at)}` : ""}
          </p>
          {c.reasonCode ? <p className="text-muted-foreground">{tr(knownCancelCode(c.reasonCode))}</p> : null}
        </>
      ) : enrolment.status === "REFUNDED" ? (
        <p>{t("refundedLate")}</p>
      ) : null}
      {(enrolment.keptSessions ?? 0) > 0 ? <p className="text-muted-foreground">{t("kept", { count: enrolment.keptSessions ?? 0 })}</p> : null}
    </section>
  );
}

function RefundLines({ enrolment, totals }: { enrolment: GroupEnrolment; totals: { owed: number; approved: number; returned: number } }) {
  const t = useTranslations("lessons.refund");
  const amount = useAmount();
  return (
    <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" aria-label={t("title")} data-testid="enrolment-refund">
      <h2 className="flex items-center gap-2 text-lg font-semibold">
        <InfoIcon className="size-5 text-primary" aria-hidden />
        {t("title")}
      </h2>
      {totals.owed > 0 ? <p data-line="owed">{t("owed", { amount: amount(totals.owed, enrolment.currencyCode) })}</p> : null}
      {totals.approved > 0 ? <p data-line="approved">{t("approved", { amount: amount(totals.approved, enrolment.currencyCode) })}</p> : null}
      {totals.returned > 0 ? <p data-line="returned">{t("returned", { amount: amount(totals.returned, enrolment.currencyCode) })}</p> : null}
    </section>
  );
}
