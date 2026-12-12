"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, CircleCheckIcon, InfoIcon, ReceiptIcon, VideoOffIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useDataSaver } from "@/components/data-saver";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ServiceKindLabel } from "@/components/tutoring/service-kind";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { scaleInterval } from "@/lib/data-saver";
import { HOLD_POLL_MS, LESSONS_GC_MS, fetchBooking, lk } from "@/lib/lessons/queries";
import { hasReceipt, isReportableLesson, knownCancelCode, receiptHref, referenceOf, refundLineOf, windowNeedsRefresh } from "@/lib/lessons/rules";
import type { Booking } from "@/lib/lessons/types";
import { serviceKind } from "@/lib/tutoring/services";
import { showsTutorZone, zoneLabel } from "@/lib/tutoring/week";
import { StatusChip, useAmount, useNow, useWhen } from "./hooks";
import { CancelLesson, DisputeLesson, JoinControls } from "./lesson-actions";
import { PayPanel } from "./pay-panel";
import { ReviewPanel } from "@/components/reviews/review-panel";
import { ReportLesson } from "./report-lesson";

/**
 * One lesson of the family (`/tutoring/lessons/{bookingId}`): the lesson in a card with its status chip, and below it what the
 * status allows, as the API says: the pay step with the hold's countdown for a held one, Join (from ten minutes before) and
 * Cancel for a paid one, a dispute while its window is open for a completed one, and for a cancelled or refunded one who
 * cancelled, why and how far the refund is. The page is read again every half minute only while a hold runs.
 */
export function LessonDetail({ bookingId, now: nowOverride }: { bookingId: string; now?: number }) {
  return <TutoringArea>{() => <Detail bookingId={bookingId} {...(nowOverride !== undefined ? { now: nowOverride } : {})} />}</TutoringArea>;
}

function Detail({ bookingId, now: nowOverride }: { bookingId: string; now?: number }) {
  const t = useTranslations("lessons.detail");
  const problemText = useProblemText();
  const { saver } = useDataSaver();
  const now = useNow(15_000, true, nowOverride);
  const booking = useQuery({
    queryKey: lk.booking(bookingId),
    queryFn: () => fetchBooking(bookingId),
    gcTime: LESSONS_GC_MS,
    staleTime: 0,
    refetchOnWindowFocus: false,
    retry: false,
    // A held booking while its hold runs, and a paid one while its join window opens (so Join and Watch follow the API's answer).
    refetchInterval: (query) => (query.state.data?.status === "HELD" || (query.state.data && windowNeedsRefresh(query.state.data, Date.now())) ? scaleInterval(HOLD_POLL_MS, saver) : false),
  });

  if (booking.error instanceof ApiRequestError && booking.error.status === 404) return <NothingHere />;
  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-6" data-testid="lesson-detail">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href="/tutoring/lessons">
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      {booking.isPending ? <LoadingRows rows={3} /> : null}
      {booking.isError ? <ErrorNotice message={problemText(booking.error, t("loadFailed"))} onRetry={() => void booking.refetch()} /> : null}
      {booking.data ? <LessonBody booking={booking.data} now={now} /> : null}
    </div>
  );
}

export function LessonBody({ booking, now }: { booking: Booking; now: number }) {
  const t = useTranslations("lessons.detail");
  const id = booking.id ?? "";
  const status = booking.status;
  const caps = booking.capabilities;
  const refund = refundLineOf(booking.refund);

  return (
    <>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <h1 className="text-2xl font-bold">{t("title", { name: booking.tutor?.displayName ?? "" })}</h1>
        <StatusChip status={status} />
      </div>
      {status === "CONFIRMED" ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl bg-accent p-4 text-sm font-medium text-accent-foreground" data-testid="lesson-booked">
          <CircleCheckIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
          {t("booked")}
        </p>
      ) : null}

      <LessonSummary booking={booking} />

      {status === "HELD" || status === "EXPIRED" ? <PayPanel booking={booking} now={now} /> : null}

      {status === "CONFIRMED" || status === "IN_PROGRESS" ? (
        <section className="flex flex-col gap-4 rounded-3xl border bg-card p-5" aria-label={t("actions")} data-testid="lesson-actions">
          <JoinControls lesson={booking} role="family" now={now} />
          <p className="flex items-start gap-2 text-sm text-muted-foreground" data-testid="not-recorded">
            <VideoOffIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t("notRecorded")}
          </p>
          {status === "CONFIRMED" ? <CancelLesson id={id} role="family" freeUntil={caps?.cancelFreeUntil} /> : null}
        </section>
      ) : null}

      {status === "COMPLETED" ? (
        <section className="flex flex-col gap-3 rounded-3xl border bg-card p-5" aria-label={t("actions")} data-testid="lesson-complete">
          <p className="text-sm text-muted-foreground">{t("completedBody")}</p>
          {caps?.canDispute ? <DisputeLesson id={id} until={caps.disputeUntil} /> : null}
        </section>
      ) : null}

      {/* M50: absent while reviews are off in the country; otherwise "Rate this lesson" once it is completed and the family's own review. */}
      <ReviewPanel source={{ kind: "booking", id }} state={booking.review} />

      {booking.dispute ? <DisputeInfo booking={booking} /> : null}

      {status === "CANCELLED" || status === "REFUNDED" ? <Cancelled booking={booking} /> : null}
      {refund ? <RefundLine booking={booking} line={refund} /> : null}

      {hasReceipt(status) || isReportableLesson(status) ? (
        <div className="flex flex-wrap items-center gap-2" data-testid="lesson-more">
          {hasReceipt(status) ? (
            <Button asChild variant="outline" className="min-h-11" data-testid="lesson-receipt-link">
              <Link href={receiptHref(id)}>
                <ReceiptIcon aria-hidden />
                {t("receipt")}
              </Link>
            </Button>
          ) : null}
          {isReportableLesson(status) ? <ReportLesson bookingId={id} /> : null}
        </div>
      ) : null}
    </>
  );
}

/** The lesson as the family reads it: who, what kind, when (in their zone, named), how long and the price. */
export function LessonSummary({ booking }: { booking: Booking }) {
  const t = useTranslations("lessons.detail");
  const locale = useLocale();
  const when = useWhen();
  const amount = useAmount();
  const kind = serviceKind({ deliveryMode: "ONLINE", mediaFormat: booking.mediaFormat === "AUDIO" ? "AUDIO" : "VIDEO", teachingType: "INDIVIDUAL" });
  const tutorZone = booking.timeZone;
  const reference = referenceOf(booking.reference);
  return (
    <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[10rem_1fr]" data-testid="lesson-summary">
      {reference ? (
        <>
          <dt className="text-muted-foreground">{t("reference")}</dt>
          <dd className="font-mono font-semibold" data-testid="summary-reference">
            {reference}
          </dd>
        </>
      ) : null}
      <dt className="text-muted-foreground">{t("learner")}</dt>
      <dd className="font-semibold break-words" data-testid="summary-learner">
        {booking.learner?.firstName}
      </dd>
      <dt className="text-muted-foreground">{t("tutor")}</dt>
      <dd className="font-semibold break-words">{booking.tutor?.displayName}</dd>
      <dt className="text-muted-foreground">{t("kind")}</dt>
      <dd>
        <ServiceKindLabel kind={kind} />
      </dd>
      <dt className="text-muted-foreground">{t("when")}</dt>
      <dd data-testid="summary-when">
        <p className="font-semibold">{when.range(booking.startsAt, booking.endsAt)}</p>
        <p className="text-xs text-muted-foreground">
          {t("yourZone", { zone: when.zoneName(booking.startsAt) })}
          {showsTutorZone(when.zone, tutorZone, booking.startsAt) && tutorZone ? ` ${t("tutorZone", { zone: zoneLabel(tutorZone, booking.startsAt ?? new Date(), locale) })}` : ""}
        </p>
      </dd>
      <dt className="text-muted-foreground">{t("length")}</dt>
      <dd>{t("minutes", { minutes: booking.durationMinutes ?? 0 })}</dd>
      <dt className="text-muted-foreground">{t("price")}</dt>
      <dd className="font-semibold tabular-nums">{amount(booking.priceMinor, booking.currencyCode)}</dd>
    </dl>
  );
}

function Cancelled({ booking }: { booking: Booking }) {
  const t = useTranslations("lessons.detail");
  const tr = useTranslations("lessons.reasons.cancel");
  const tb = useTranslations("lessons.cancelledBy");
  const when = useWhen();
  const c = booking.cancellation;
  if (!c) return null;
  const known = (["FAMILY", "TUTOR", "PLATFORM"] as const).find((role) => role === c.byRole);
  return (
    <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" aria-label={t("cancelledTitle")} data-testid="lesson-cancelled">
      <h2 className="text-lg font-semibold">{t("cancelledTitle")}</h2>
      <p>
        {known ? tb(known) : t("cancelledGeneric")}
        {c.at ? ` · ${when.day(c.at)}, ${when.clock(c.at)}` : ""}
      </p>
      {c.reasonCode ? <p className="text-muted-foreground">{tr(knownCancelCode(c.reasonCode))}</p> : null}
    </section>
  );
}

function RefundLine({ booking, line }: { booking: Booking; line: "owed" | "approved" | "returned" }) {
  const t = useTranslations("lessons.refund");
  const amount = useAmount();
  const when = useWhen();
  const r = booking.refund;
  return (
    <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" aria-label={t("title")} data-testid="lesson-refund" data-refund={r?.status}>
      <h2 className="flex items-center gap-2 text-lg font-semibold">
        <InfoIcon className="size-5 text-primary" aria-hidden />
        {t("title")}
      </h2>
      <p>{t(line, { amount: amount(r?.amountMinor, r?.currencyCode) })}</p>
      {line === "returned" && r?.recordedAt ? <p className="text-muted-foreground">{t("returnedOn", { when: `${when.day(r.recordedAt)}, ${when.clock(r.recordedAt)}` })}</p> : null}
    </section>
  );
}

function DisputeInfo({ booking }: { booking: Booking }) {
  const t = useTranslations("lessons.dispute");
  const tr = useTranslations("lessons.reasons.dispute");
  const d = booking.dispute;
  if (!d) return null;
  const decided = d.status === "DECIDED";
  return (
    <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" aria-label={t("infoTitle")} data-testid="lesson-dispute">
      <h2 className="text-lg font-semibold">{t("infoTitle")}</h2>
      <p>{decided ? (d.outcome === "REFUNDED" ? t("decidedRefunded") : t("decidedCompleted")) : t("open")}</p>
      {d.reasonCode ? <p className="text-muted-foreground">{tr(d.reasonCode)}</p> : null}
    </section>
  );
}
