"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { useMoney } from "@/components/fees/fees-ui";
import { useOnce } from "@/components/fees/use-once";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Link } from "@/i18n/navigation";
import { hasProblemCode } from "@/lib/console/errors";
import { afterStart } from "@/lib/payments/checkout";
import { startPayment } from "@/lib/payments/queries";
import { rememberPayment } from "@/lib/payments/return-memory";
import { PAYMENT_RETURN_PATH } from "@/lib/payments/return-path";
import { sk, type PlatformInvoice } from "@/lib/tutors/subscription";
import { useProblemText, useTutorMutation } from "./shared";
import { Notice } from "@/components/ui/notice";

/**
 * The confirmation before a tutor leaves for the payment provider's page. The amount is the invoice's (the server decides what
 * is due; nothing is sent from here but the invoice's id), the `Idempotency-Key` stays while the same request is retried and
 * a second click is stopped before it is sent. Nothing here ever says a payment succeeded: that is the return page's job,
 * from what the server confirmed.
 */
export function PayInvoiceDialog({ invoice, onClose }: { invoice: PlatformInvoice; onClose: () => void }) {
  const t = useTranslations("tutors.subscription.pay");
  const problemText = useProblemText();
  const client = useQueryClient();
  const money = useMoney();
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

  const start = useTutorMutation(
    (_: void, idempotencyKey) => startPayment({ payableType: "PLATFORM_INVOICE", payableId: invoice.id }, idempotencyKey),
    (payment) => {
      rememberPayment({ paymentId: payment.id, invoiceId: invoice.id, kind: "tutor" });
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
    // What the API refused (already paid, voided) may have changed the subscription: read it again.
    void client.invalidateQueries({ queryKey: sk.state });
    void client.invalidateQueries({ queryKey: sk.invoices });
    onClose();
  }

  if (notice === "check") {
    return (
      <Notice tone="neutral" role="status">
        {t("cannotOpen")}{" "}
        <Link href={PAYMENT_RETURN_PATH} className="inline-flex min-h-11 items-center font-semibold text-brand underline-offset-4 hover:underline">
          {t("checkStarted")}
        </Link>
      </Notice>
    );
  }

  const error = start.isError
    ? [problemText(start.error, t("failed")), hasProblemCode(start.error, "payment.payable_not_found") ? t("notAvailableHelp") : ""].filter(Boolean).join(" ")
    : notice === "unsafe"
      ? t("unsafeLink")
      : null;

  return (
    <ConfirmDialog
      destructive={false}
      title={t("confirmTitle")}
      description={t("confirmBody", { number: invoice.invoiceNo, amount: money(invoice.amountMinor ?? 0, invoice.currencyCode) })}
      confirmLabel={leaving ? t("opening") : t("continue")}
      pending={start.isPending || leaving}
      error={error}
      onConfirm={() =>
        once.run(() => {
          setNotice(null);
          start.mutate(undefined, { onError: release });
        })
      }
      onClose={close}
    />
  );
}
