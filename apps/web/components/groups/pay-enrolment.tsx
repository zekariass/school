"use client";

import { useQueryClient } from "@tanstack/react-query";
import { ClockIcon, CreditCardIcon, Loader2Icon, TimerOffIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { useOnce } from "@/components/fees/use-once";
import { useAmount, useNow } from "@/components/lessons/hooks";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { hasProblemCode } from "@/lib/console/errors";
import { gk } from "@/lib/groups/queries";
import { groupClassHref, groupPayStepOf } from "@/lib/groups/rules";
import type { GroupEnrolment } from "@/lib/groups/types";
import { formatCountdown, holdRemainingMs } from "@/lib/lessons/rules";
import { afterStart } from "@/lib/payments/checkout";
import { startPayment } from "@/lib/payments/queries";
import { rememberPayment } from "@/lib/payments/return-memory";
import { PAYMENT_RETURN_PATH } from "@/lib/payments/return-path";

/**
 * The pay step of a held enrolment: the time left of the hold (from `holdExpiresAt`, counted down here and confirmed by the API,
 * which decides `canPay`), the amount for the whole time, and "Pay", which leaves for the payment provider's page through the
 * payment core (`POST /payments {payableType: GROUP_ENROLMENT}`). Nothing here ever says the payment worked: the provider sends
 * the payer back to the return page, which asks the server. A hold that ran out explains it (no money was taken) and offers to
 * start again from the class.
 */
export function PayEnrolmentPanel({ enrolment, now: nowOverride }: { enrolment: GroupEnrolment; now?: number }) {
  const t = useTranslations("groupClasses.pay");
  const client = useQueryClient();
  const now = useNow(1000, true, nowOverride);
  const step = groupPayStepOf(enrolment, now);
  const remaining = holdRemainingMs(enrolment.holdExpiresAt, now);
  const amount = useAmount();
  const [dialog, setDialog] = useState(false);

  // When the clock runs out the API is asked once more: it alone says the hold is over.
  const ranOut = enrolment.status === "HELD" && remaining <= 0;
  useEffect(() => {
    if (ranOut && enrolment.id) void client.invalidateQueries({ queryKey: gk.enrolment(enrolment.id) });
  }, [ranOut, enrolment.id, client]);

  if (step === "expired") return <HoldExpired classId={enrolment.classId} />;
  if (step === "checking") return <PaymentChecking />;
  if (step !== "pay") return null;

  return (
    <section aria-labelledby="group-pay-title" className="flex flex-col gap-4 rounded-3xl border bg-card p-5" data-testid="group-pay-panel">
      <h2 id="group-pay-title" className="flex items-center gap-2 text-lg font-semibold">
        <CreditCardIcon className="size-5 text-primary" aria-hidden />
        {t("title")}
      </h2>
      <p className="text-sm text-muted-foreground">{t("lead")}</p>
      <p className="flex items-center gap-2 text-base" data-testid="group-hold-countdown">
        <ClockIcon className="size-5 shrink-0 text-primary" aria-hidden />
        <span>{t("timeLeft")}</span>
        <time className="font-bold tabular-nums" role="timer" aria-live="off" dateTime={enrolment.holdExpiresAt}>
          {formatCountdown(remaining)}
        </time>
      </p>
      {remaining <= 60_000 ? (
        <p role="status" className="text-sm font-medium text-destructive" data-testid="group-hold-last-minute">
          {t("lastMinute")}
        </p>
      ) : null}
      <p className="text-xl font-bold" data-testid="group-pay-amount">
        {t("amount", { amount: amount(enrolment.amountMinor, enrolment.currencyCode) })}
      </p>
      <Button type="button" className="min-h-12 w-full sm:w-auto sm:self-start" onClick={() => setDialog(true)} disabled={enrolment.capabilities?.canPay === false} data-testid="group-pay-now">
        {t("pay")}
      </Button>
      {dialog ? <PayEnrolmentDialog enrolment={enrolment} onClose={() => setDialog(false)} /> : null}
    </section>
  );
}

/**
 * A held place whose payment has started but is not confirmed (the API says `canPay: false` while the hold still runs): the page
 * says it is being checked and leads to the payment return page, which asks the server. It never says the payment worked.
 */
export function PaymentChecking() {
  const t = useTranslations("groupClasses.pay");
  return (
    <section className="flex flex-col items-start gap-3 rounded-3xl border bg-card p-5" role="status" data-testid="group-payment-checking">
      <h2 className="flex items-center gap-2 text-lg font-semibold">
        <Loader2Icon className="size-5 text-primary motion-safe:animate-spin" aria-hidden />
        {t("checkingTitle")}
      </h2>
      <p className="text-muted-foreground">{t("checkingBody")}</p>
      <Button asChild variant="outline" className="min-h-11">
        <Link href={PAYMENT_RETURN_PATH}>{t("checkStarted")}</Link>
      </Button>
    </section>
  );
}

/** A hold that ran out: no money was taken; the family starts again from the class's times. */
export function HoldExpired({ classId }: { classId: string | undefined }) {
  const t = useTranslations("groupClasses.pay");
  return (
    <section className="flex flex-col items-start gap-3 rounded-3xl border border-dashed bg-card/50 p-5" role="status" data-testid="group-hold-expired">
      <span aria-hidden className="grid size-12 place-items-center rounded-2xl bg-accent">
        <TimerOffIcon className="size-6 text-primary" />
      </span>
      <h2 className="text-lg font-semibold">{t("expiredTitle")}</h2>
      <p className="text-muted-foreground">{t("expiredBody")}</p>
      <Button asChild className="min-h-11">
        <Link href={classId ? groupClassHref(classId) : "/tutoring/group-classes"}>{t("startAgain")}</Link>
      </Button>
    </section>
  );
}

/**
 * The confirmation before leaving for the provider's page. The amount is the enrolment's (the server decides what is due: only
 * the enrolment's id is sent), the `Idempotency-Key` stays while the same request is retried after a lost answer, and a second
 * click is stopped before it is sent.
 */
export function PayEnrolmentDialog({ enrolment, onClose }: { enrolment: GroupEnrolment; onClose: () => void }) {
  const t = useTranslations("groupClasses.pay");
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

  const enrolmentId = enrolment.id ?? "";
  const start = useTutorMutation(
    (_: void, idempotencyKey) => startPayment({ payableType: "GROUP_ENROLMENT", payableId: enrolment.payableId ?? enrolmentId }, idempotencyKey),
    (payment) => {
      rememberPayment({ paymentId: payment.id, invoiceId: enrolmentId, kind: "group" });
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
    // What the API refused (a hold that ran out, a payment in progress) may have changed the enrolment: read it again.
    void client.invalidateQueries({ queryKey: gk.enrolment(enrolmentId) });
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
      description={t("confirmBody", { amount: amount(enrolment.amountMinor, enrolment.currencyCode) })}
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
