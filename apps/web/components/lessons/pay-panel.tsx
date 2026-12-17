"use client";

import { useQueryClient } from "@tanstack/react-query";
import { ClockIcon, CreditCardIcon, TimerOffIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { useOnce } from "@/components/fees/use-once";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { hasProblemCode } from "@/lib/console/errors";
import { lk } from "@/lib/lessons/queries";
import { formatCountdown, holdRemainingMs, payStepOf } from "@/lib/lessons/rules";
import type { Booking } from "@/lib/lessons/types";
import { afterStart } from "@/lib/payments/checkout";
import { startPayment } from "@/lib/payments/queries";
import { rememberPayment } from "@/lib/payments/return-memory";
import { PAYMENT_RETURN_PATH } from "@/lib/payments/return-path";
import { useAmount, useNow } from "./hooks";

/**
 * The pay step of a held lesson: the time left of the hold (from `holdExpiresAt`, counted down here and confirmed by the API,
 * which decides `canPay`), the amount, and "Pay", which leaves for the payment provider's page through the payment core
 * (`POST /payments {payableType: TUTORING_BOOKING}`). Nothing here ever says the payment worked: the provider sends the payer
 * back to the return page, which asks the server. A hold that ran out explains it (no money was taken) and offers to start again.
 */
export function PayPanel({ booking, now: nowOverride }: { booking: Booking; now?: number }) {
  const t = useTranslations("lessons.pay");
  const client = useQueryClient();
  const now = useNow(1000, true, nowOverride);
  const step = payStepOf(booking, now);
  const remaining = holdRemainingMs(booking.holdExpiresAt, now);
  const amount = useAmount();
  const [dialog, setDialog] = useState(false);

  // When the clock runs out the API is asked once more: it alone says the hold is over.
  const ranOut = booking.status === "HELD" && remaining <= 0;
  useEffect(() => {
    if (ranOut && booking.id) void client.invalidateQueries({ queryKey: lk.booking(booking.id) });
  }, [ranOut, booking.id, client]);

  if (step === "expired") return <HoldExpired tutorId={booking.tutor?.id} />;
  if (step !== "pay") return null;

  return (
    <section aria-labelledby="pay-title" className="flex flex-col gap-4 rounded-3xl border bg-card p-5" data-testid="pay-panel">
      <h2 id="pay-title" className="flex items-center gap-2 text-lg font-semibold">
        <CreditCardIcon className="size-5 text-primary" aria-hidden />
        {t("title")}
      </h2>
      <p className="text-sm text-muted-foreground">{t("lead")}</p>
      <p className="flex items-center gap-2 text-base" data-testid="hold-countdown">
        <ClockIcon className="size-5 shrink-0 text-primary" aria-hidden />
        <span>{t("timeLeft")}</span>
        <time className="font-bold tabular-nums" role="timer" aria-live="off" dateTime={booking.holdExpiresAt}>
          {formatCountdown(remaining)}
        </time>
      </p>
      {remaining <= 60_000 ? (
        <p role="status" className="text-sm font-medium text-destructive" data-testid="hold-last-minute">
          {t("lastMinute")}
        </p>
      ) : null}
      <p className="text-xl font-bold" data-testid="pay-amount">
        {t("amount", { amount: amount(booking.priceMinor, booking.currencyCode) })}
      </p>
      <Button type="button" className="min-h-12 w-full sm:w-auto sm:self-start" onClick={() => setDialog(true)} disabled={booking.capabilities?.canPay === false} data-testid="pay-now">
        {t("pay")}
      </Button>
      {dialog ? <PayLessonDialog booking={booking} onClose={() => setDialog(false)} /> : null}
    </section>
  );
}

/** A hold that ran out: no money was taken; the family starts again from the tutor's times. */
export function HoldExpired({ tutorId }: { tutorId: string | undefined }) {
  const t = useTranslations("lessons.pay");
  return (
    <section className="flex flex-col items-start gap-3 rounded-3xl border border-dashed bg-card/50 p-5" role="status" data-testid="hold-expired">
      <span aria-hidden className="grid size-12 place-items-center rounded-2xl bg-accent">
        <TimerOffIcon className="size-6 text-primary" />
      </span>
      <h2 className="text-lg font-semibold">{t("expiredTitle")}</h2>
      <p className="text-muted-foreground">{t("expiredBody")}</p>
      <Button asChild className="min-h-11">
        <Link href={tutorId ? `/tutor-directory/${tutorId}` : "/tutor-directory"}>{t("startAgain")}</Link>
      </Button>
    </section>
  );
}

/**
 * The confirmation before leaving for the provider's page. The amount is the booking's (the server decides what is due:
 * only the booking's id is sent), the `Idempotency-Key` stays while the same request is retried after a lost answer, and a
 * second click is stopped before it is sent.
 */
export function PayLessonDialog({ booking, onClose }: { booking: Booking; onClose: () => void }) {
  const t = useTranslations("lessons.pay");
  const problemText = useProblemText();
  const client = useQueryClient();
  const router = useRouter();
  const amount = useAmount();
  const once = useOnce();
  const { release } = once;
  const [leaving, setLeaving] = useState(false);
  const [notice, setNotice] = useState<"unsafe" | "check" | null>(null);

  // The browser's Back button may restore this page as it was left: the button must work again.
  useEffect(() => {
    const restore = (event: PageTransitionEvent) => {
      if (!event.persisted) return;
      setLeaving(false);
      release();
    };
    window.addEventListener("pageshow", restore);
    return () => window.removeEventListener("pageshow", restore);
  }, [release]);

  const bookingId = booking.id ?? "";
  const start = useTutorMutation(
    (_: void, idempotencyKey) => startPayment({ payableType: "TUTORING_BOOKING", payableId: booking.payableId ?? bookingId }, idempotencyKey),
    (payment) => {
      rememberPayment({ paymentId: payment.id, invoiceId: bookingId, kind: "lesson" });
      const next = afterStart(payment);
      if (next.kind === "redirect") {
        setLeaving(true);
        // The answer holds the checkout link: it is used once and not kept.
        window.location.assign(next.url);
        return;
      }
      setNotice(next.kind);
      release();
    },
  );

  function close() {
    // What the API refused (a hold that ran out, a payment in progress) may have changed the booking: read it again.
    void client.invalidateQueries({ queryKey: lk.booking(bookingId) });
    onClose();
  }

  if (notice === "check") {
    return (
      <p role="status" className="rounded-2xl bg-muted p-4 text-sm">
        {t("cannotOpen")}{" "}
        <Link href={PAYMENT_RETURN_PATH} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
          {t("checkStarted")}
        </Link>
      </p>
    );
  }

  const inProgress = start.isError && hasProblemCode(start.error, "tutoring.payment_in_progress");
  const error = start.isError ? problemText(start.error, t("failed")) : notice === "unsafe" ? t("unsafeLink") : null;

  return (
    <ConfirmDialog
      destructive={false}
      title={t("confirmTitle")}
      description={t("confirmBody", { amount: amount(booking.priceMinor, booking.currencyCode) })}
      confirmLabel={leaving ? t("opening") : inProgress ? t("checkStarted") : t("continue")}
      pending={start.isPending || leaving}
      error={error}
      onConfirm={() => {
        if (inProgress) {
          router.push(PAYMENT_RETURN_PATH);
          return;
        }
        once.run(() => {
          setNotice(null);
          start.mutate(undefined, { onError: release });
        });
      }}
      onClose={close}
    />
  );
}
