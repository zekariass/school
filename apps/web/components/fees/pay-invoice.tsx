"use client";

import { useQueryClient } from "@tanstack/react-query";
import { WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState, useSyncExternalStore } from "react";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage, hasProblemCode } from "@/lib/console/errors";
import { invoiceTakesPayment } from "@/lib/fees/payments";
import { fk, type GuardianInvoiceDetail } from "@/lib/fees/queries";
import { afterStart, type Payable } from "@/lib/payments/checkout";
import { startPayment } from "@/lib/payments/queries";
import { parseRemembered, readRememberedRaw, rememberPayment } from "@/lib/payments/return-memory";
import { PAYMENT_RETURN_PATH } from "@/lib/payments/return-path";
import { useMoney } from "./fees-ui";
import { useOnce } from "./use-once";

type Choice = Payable & { description: string };

const subscribeNever = () => () => undefined;

/**
 * Paying an invoice in the app. Offered only when the API says this guardian can pay and the invoice still asks for money;
 * the amount is the invoice's, decided by the server, never sent from here. The payer confirms, the server opens a checkout
 * at the payment provider and the browser goes to the `https` address the API returned. Nothing on this page ever says a
 * payment succeeded: that is the return page's job, from what the server confirmed.
 */
export function PayInvoice({ invoice }: { invoice: GuardianInvoiceDetail }) {
  const t = useTranslations("family.fees.pay");
  const money = useMoney();
  const [choice, setChoice] = useState<Choice | null>(null);
  // Each press of a button is a dialog of its own (one that was closed or answered must not linger).
  const [opened, setOpened] = useState(0);
  const choose = (next: Choice) => {
    setOpened((n) => n + 1);
    setChoice(next);
  };
  const remembered = parseRemembered(useSyncExternalStore(subscribeNever, readRememberedRaw, () => null));
  const open = invoiceTakesPayment(invoice.status) && invoice.balanceMinor > 0;
  if (!open) return null;
  const startedHere = remembered?.kind === "fees" && remembered.invoiceId === invoice.id;
  if (!invoice.canPay && !startedHere) return null;
  // One instalment at a time is offered only where there is a choice to make.
  const instalments = invoice.installments.length > 1 ? invoice.installments.filter((i) => i.paidMinor < i.amountMinor) : [];

  return (
    <Card className="shadow-none" data-testid="family-pay">
      <CardContent className="flex flex-col gap-3">
        {startedHere ? (
          <p className="text-sm">
            {t("started")}{" "}
            <Link href={PAYMENT_RETURN_PATH} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
              {t("checkStarted")}
            </Link>
          </p>
        ) : null}
        {invoice.canPay ? (
          <>
            <p className="text-lg font-bold">{t("stillToPay", { amount: money(invoice.balanceMinor, invoice.currencyCode) })}</p>
            <div className="flex flex-wrap gap-2">
              <Button
                className="min-h-11"
                onClick={() =>
                  choose({
                    payableType: "SCHOOL_INVOICE",
                    payableId: invoice.id,
                    description: t("confirmInvoice", { number: invoice.number, amount: money(invoice.balanceMinor, invoice.currencyCode) }),
                  })
                }
              >
                <WalletIcon className="size-4" aria-hidden />
                {t("button")}
              </Button>
              {instalments.map((instalment) => (
                <Button
                  key={instalment.id}
                  variant="outline"
                  className="min-h-11"
                  onClick={() =>
                    choose({
                      payableType: "SCHOOL_INVOICE_INSTALLMENT",
                      payableId: instalment.id,
                      description: t("confirmInstalment", { number: invoice.number, installment: instalment.number }),
                    })
                  }
                >
                  {t("instalmentButton", { number: instalment.number })}
                </Button>
              ))}
            </div>
            <p className="text-sm text-muted-foreground">{t("hint")}</p>
          </>
        ) : null}
        {choice ? <PayDialog key={opened} choice={choice} invoiceId={invoice.id} onClose={() => setChoice(null)} /> : null}
      </CardContent>
    </Card>
  );
}

/**
 * The confirmation before leaving the site. Its `Idempotency-Key` stays while the same request is retried (a payment service
 * that did not answer), and the server keeps one live attempt per invoice whatever the browser sends.
 */
function PayDialog({ choice, invoiceId, onClose }: { choice: Choice; invoiceId: string; onClose: () => void }) {
  const t = useTranslations("family.fees.pay");
  const client = useQueryClient();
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

  const start = useSubmit({
    mutationFn: (_: void, idempotencyKey) => startPayment({ payableType: choice.payableType, payableId: choice.payableId }, idempotencyKey),
    errorFallback: t("failed"),
    toastOnError: false,
    // The answer holds the checkout link: it is not kept.
    gcTime: 0,
    onSuccess: (payment) => {
      rememberPayment({ paymentId: payment.id, invoiceId });
      const next = afterStart(payment);
      if (next.kind === "redirect") {
        setLeaving(true);
        window.location.assign(next.url);
        return;
      }
      setNotice(next.kind);
      release();
    },
  });

  function close() {
    // What the API refused (nothing due, already paid) may have changed the invoice: read it again.
    void client.invalidateQueries({ queryKey: fk.family });
    onClose();
  }

  const error = start.isError
    ? [errorMessage(start.error, t("failed")), hasProblemCode(start.error, "payment.payable_not_found") ? t("notAvailableHelp") : ""]
        .filter(Boolean)
        .join(" ")
    : notice === "unsafe"
      ? t("unsafeLink")
      : null;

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

  return (
    <ConfirmDialog
      destructive={false}
      title={t("confirmTitle")}
      description={`${choice.description} ${t("leaveNotice")}`}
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
