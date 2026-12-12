"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CalendarClockIcon, CheckIcon, FlagIcon, RotateCcwIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { StatusChip, useAmount, useWhen } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { P } from "@/lib/console/permissions";
import { fetchOpsBooking, lk, opsCancelBooking, opsDecideDispute, opsRefundBooking, opsRescheduleBooking } from "@/lib/lessons/queries";
import { canReschedule, opsActionsFor } from "@/lib/lessons/ops";
import { decisionReasonsFor, knownCancelCode, knownDecisionReason, knownOutcome, knownSettlement, referenceOf, refundLineOf } from "@/lib/lessons/rules";
import { PLATFORM_CANCEL_REASONS, REFUND_REASONS, type DisputeDecisionReason, type PlatformBooking, type PlatformCancelReason, type PlatformRefundReason } from "@/lib/lessons/types";
import { useCan } from "./console-context";
import { RescheduleDialog } from "./lessons-reschedule-dialog";
import { ErrorNotice, LoadingRows } from "./states";
import { SECTION_ICONS } from "./section-icons";

type Dialog = { kind: "cancel" } | { kind: "move" } | { kind: "refund" } | { kind: "decide"; outcome: "COMPLETED" | "REFUNDED" } | null;

/**
 * One booking for platform operations (`/platform/tutoring/bookings/{id}`): ids, times, money, settlement, the cancellation,
 * the refund and a dispute with the family's note (plain text). Opening it is one audited, rate-limited read (the note is the
 * family's words), so the read never refetches by itself and nothing is kept once the screen is left. Cancel, refund and
 * decide need `platform.tutoring.manage`; so does Move (a CONFIRMED lesson that has not started, to another start of the same length the tutor offers; no money changes); each takes a reason code from a closed list, and the API's refusals (a lesson of the
 * operator's own, a booking in the wrong state) are shown inside the dialog in its words.
 */
export function OpsBookingDetail({ bookingId }: { bookingId: string }) {
  const t = useTranslations("lessons.ops");
  const manage = useCan(P.tutoringManage);
  const finance = useCan(P.tutoringFinance);
  const allowed = manage || finance;
  const problemText = useProblemText();
  const booking = useQuery({
    queryKey: lk.opsBooking(bookingId),
    queryFn: () => fetchOpsBooking(bookingId),
    // Each read is counted and audited: no automatic refetching, and nothing is kept once nobody looks at it.
    gcTime: 0,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    enabled: allowed,
  });
  if (!allowed) return <NothingHere homeHref="/platform" />;
  if (booking.error instanceof ApiRequestError && booking.error.status === 404) return <NothingHere homeHref="/platform" />;

  return (
    <div className={pageContainerClass("narrow")}>
      <Link href="/platform/tutoring/bookings" className="inline-flex w-fit items-center gap-2 text-sm font-semibold text-muted-foreground hover:text-foreground">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <PageHeader icon={SECTION_ICONS.tutoringBookings} title={t("detail.title")} />
      {booking.isPending ? <LoadingRows rows={4} /> : null}
      {booking.isError ? <ErrorNotice message={problemText(booking.error, t("loadFailed"))} onRetry={() => void booking.refetch()} /> : null}
      {booking.data ? <Detail booking={booking.data} canManage={manage} /> : null}
    </div>
  );
}

function Detail({ booking, canManage }: { booking: PlatformBooking; canManage: boolean }) {
  const t = useTranslations("lessons.ops.detail");
  const tr = useTranslations("lessons.refund");
  const tc = useTranslations("lessons.reasons.cancel");
  const tb = useTranslations("lessons.cancelledBy");
  const td = useTranslations("lessons.reasons.dispute");
  const when = useWhen();
  const amount = useAmount();
  const problemText = useProblemText();
  const client = useQueryClient();
  const [dialog, setDialog] = useState<Dialog>(null);
  const actions = opsActionsFor(booking.status);
  const id = booking.id ?? "";

  const done = async (fresh: PlatformBooking) => {
    client.setQueryData(lk.opsBooking(id), fresh);
    await client.invalidateQueries({ queryKey: [...lk.opsRoot, "bookings"] });
    await client.invalidateQueries({ queryKey: [...lk.opsRoot, "refunds"] });
    setDialog(null);
  };
  const cancel = useMutation({ gcTime: 0, mutationFn: (code: string) => opsCancelBooking(id, code as PlatformCancelReason), onSuccess: done });
  const move = useMutation({ gcTime: 0, mutationFn: (body: Parameters<typeof opsRescheduleBooking>[1]) => opsRescheduleBooking(id, body), onSuccess: done });
  const refund = useMutation({ gcTime: 0, mutationFn: (code: string) => opsRefundBooking(id, code as PlatformRefundReason), onSuccess: done });
  const decide = useMutation({ gcTime: 0, mutationFn: (vars: { outcome: "COMPLETED" | "REFUNDED"; code: string }) => opsDecideDispute(id, vars.outcome, vars.code as DisputeDecisionReason), onSuccess: done });
  const close = () => {
    cancel.reset();
    move.reset();
    refund.reset();
    decide.reset();
    setDialog(null);
  };
  const errorOf = (m: { isError: boolean; error: unknown }) => (m.isError ? problemText(m.error, t("actionFailed")) : null);
  const refundLine = refundLineOf(booking.refund);
  const cancellation = booking.cancellation;
  const known = (["FAMILY", "TUTOR", "PLATFORM"] as const).find((role) => role === cancellation?.byRole);

  return (
    <>
      <div className="flex flex-wrap items-center gap-3">
        <StatusChip status={booking.status} />
        {knownSettlement(booking.settlement) ? <span className="text-sm text-muted-foreground">{t("settlement", { settlement: t(`settlementValues.${knownSettlement(booking.settlement)!}`) })}</span> : null}
      </div>
      <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[12rem_1fr]" data-testid="ops-booking-detail">
        {referenceOf(booking.reference) ? (
          <>
            <dt className="text-muted-foreground">{t("reference")}</dt>
            <dd className="font-mono font-semibold" data-testid="ops-detail-reference">
              {referenceOf(booking.reference)}
            </dd>
          </>
        ) : null}
        <dt className="text-muted-foreground">{t("booking")}</dt>
        <dd className="font-mono text-xs break-all">{booking.id}</dd>
        <dt className="text-muted-foreground">{t("tutor")}</dt>
        <dd className="font-mono text-xs break-all">{booking.tutorId}</dd>
        <dt className="text-muted-foreground">{t("bookedBy")}</dt>
        <dd className="font-mono text-xs break-all">{booking.bookedBy}</dd>
        <dt className="text-muted-foreground">{t("learner")}</dt>
        <dd className="font-mono text-xs break-all">{booking.learnerId}</dd>
        <dt className="text-muted-foreground">{t("when")}</dt>
        <dd className="font-semibold">
          {when.range(booking.startsAt, booking.endsAt)}
          {(booking.rescheduleCount ?? 0) > 0 ? <span className="ml-2 text-xs font-normal text-muted-foreground" data-testid="ops-moved">{t("moved", { count: booking.rescheduleCount ?? 0 })}</span> : null}
        </dd>
        <dt className="text-muted-foreground">{t("price")}</dt>
        <dd className="font-semibold tabular-nums">
          {amount(booking.priceMinor, booking.currencyCode)}
          {booking.commissionBps !== undefined ? ` · ${t("commission", { percent: booking.commissionBps / 100 })}` : ""}
        </dd>
        {booking.tutorCancellations !== undefined ? (
          <>
            <dt className="text-muted-foreground">{t("tutorCancellations")}</dt>
            <dd data-testid="ops-tutor-cancellations">{booking.tutorCancellations}</dd>
          </>
        ) : null}
        {cancellation ? (
          <>
            <dt className="text-muted-foreground">{t("cancelled")}</dt>
            <dd>
              {known ? tb(known) : t("cancelledGeneric")}
              {cancellation.at ? ` · ${when.day(cancellation.at)}, ${when.clock(cancellation.at)}` : ""}
              {cancellation.reasonCode ? ` · ${tc(knownCancelCode(cancellation.reasonCode))}` : ""}
            </dd>
          </>
        ) : null}
        {refundLine ? (
          <>
            <dt className="text-muted-foreground">{t("refund")}</dt>
            <dd data-testid="ops-refund-line">{tr(refundLine, { amount: amount(booking.refund?.amountMinor, booking.refund?.currencyCode) })}</dd>
          </>
        ) : null}
      </dl>

      {booking.dispute ? (
        <section className="flex flex-col gap-2 rounded-3xl border bg-card p-5 text-sm" aria-label={t("dispute")} data-testid="ops-dispute">
          <h2 className="flex items-center gap-2 text-lg font-semibold">
            <FlagIcon className="size-5 text-primary" aria-hidden />
            {t("dispute")}
          </h2>
          <p>{booking.dispute.status === "DECIDED" ? t("disputeDecided", { outcome: knownOutcome(booking.dispute.outcome) ? t(`outcomes.${knownOutcome(booking.dispute.outcome)!}`) : "" }) : t("disputeOpen")}</p>
          {booking.dispute.reasonCode ? <p className="text-muted-foreground">{td(booking.dispute.reasonCode)}</p> : null}
          {booking.dispute.note ? (
            <p className="rounded-2xl bg-muted/60 p-3 whitespace-pre-wrap break-words" data-testid="ops-dispute-note">
              {booking.dispute.note}
            </p>
          ) : null}
          {booking.dispute.decisionReason ? <p className="text-muted-foreground">{t("decisionReason", { reason: t(`decisionReasons.${knownDecisionReason(booking.dispute.decisionReason)}`) })}</p> : null}
        </section>
      ) : null}

      {canManage && (actions.cancel || actions.refund || actions.decide) ? (
        <div className="flex flex-wrap gap-2" data-testid="ops-actions">
          {canReschedule(booking, new Date()) ? (
            <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog({ kind: "move" })} data-testid="ops-move">
              <CalendarClockIcon aria-hidden />
              {t("moveButton")}
            </Button>
          ) : null}
          {actions.cancel ? (
            <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog({ kind: "cancel" })} data-testid="ops-cancel">
              <XIcon aria-hidden />
              {t("cancelButton")}
            </Button>
          ) : null}
          {actions.refund ? (
            <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog({ kind: "refund" })} data-testid="ops-refund">
              <RotateCcwIcon aria-hidden />
              {t("refundButton")}
            </Button>
          ) : null}
          {actions.decide ? (
            <>
              <Button type="button" className="min-h-11" onClick={() => setDialog({ kind: "decide", outcome: "COMPLETED" })} data-testid="ops-decide-completed">
                <CheckIcon aria-hidden />
                {t("decideCompleted")}
              </Button>
              <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog({ kind: "decide", outcome: "REFUNDED" })} data-testid="ops-decide-refunded">
                <RotateCcwIcon aria-hidden />
                {t("decideRefunded")}
              </Button>
            </>
          ) : null}
        </div>
      ) : null}

      {dialog?.kind === "cancel" ? (
        <LessonReasonDialog
          title={t("cancelTitle")}
          description={t("cancelBody")}
          confirmLabel={t("cancelConfirm")}
          reasonLabel={t("reason")}
          codes={PLATFORM_CANCEL_REASONS}
          codeText={(code) => tc(code)}
          pending={cancel.isPending}
          error={errorOf(cancel)}
          onSubmit={(code) => cancel.mutate(code)}
          onClose={close}
        />
      ) : null}
      {dialog?.kind === "move" ? <RescheduleDialog booking={booking} pending={move.isPending} error={errorOf(move)} onSubmit={(body) => move.mutate(body)} onClose={close} /> : null}
      {dialog?.kind === "refund" ? (
        <LessonReasonDialog
          title={t("refundTitle")}
          description={t("refundBody")}
          confirmLabel={t("refundConfirm")}
          reasonLabel={t("reason")}
          codes={REFUND_REASONS}
          codeText={(code) => t(`refundReasons.${code}`)}
          pending={refund.isPending}
          error={errorOf(refund)}
          onSubmit={(code) => refund.mutate(code)}
          onClose={close}
        />
      ) : null}
      {dialog?.kind === "decide" ? (
        <LessonReasonDialog
          title={dialog.outcome === "COMPLETED" ? t("decideCompletedTitle") : t("decideRefundedTitle")}
          description={dialog.outcome === "COMPLETED" ? t("decideCompletedBody") : t("decideRefundedBody")}
          confirmLabel={t("decideConfirm")}
          reasonLabel={t("reason")}
          codes={decisionReasonsFor(dialog.outcome)}
          codeText={(code) => t(`decisionReasons.${code}`)}
          pending={decide.isPending}
          error={errorOf(decide)}
          onSubmit={(code) => decide.mutate({ outcome: dialog.outcome, code })}
          onClose={close}
        />
      ) : null}
    </>
  );
}
