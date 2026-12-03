"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { CircleAlertIcon, CircleCheckIcon, CircleHelpIcon, ClockIcon, Loader2Icon, SearchIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useSyncExternalStore } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useDataSaver } from "@/components/data-saver";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage, hasProblemCode } from "@/lib/console/errors";
import { scaleInterval } from "@/lib/data-saver";
import { fk } from "@/lib/fees/queries";
import { outcomeOf, type Outcome } from "@/lib/payments/checkout";
import { confirmPayment, fetchPayment, pk, type PaymentStatusView } from "@/lib/payments/queries";
import { forgetPayment, parseRemembered, readRememberedRaw } from "@/lib/payments/return-memory";
import { cn } from "@/lib/utils";
import { Money } from "./fees-ui";

/** How often, and how many times, a still unconfirmed payment is read again before the page leaves it to the person. */
const POLL_MS = 5_000;
const MAX_POLLS = 24;

const subscribeNever = () => () => undefined;

const ICONS: Record<Outcome, LucideIcon> = {
  succeeded: CircleCheckIcon,
  pending: ClockIcon,
  review: SearchIcon,
  failed: CircleAlertIcon,
  cancelled: CircleAlertIcon,
  reversed: CircleAlertIcon,
};

/**
 * Where the payment provider sends the payer back. Nothing in the address is read: the page asks the server about the payment
 * this tab started, the server asks the provider, and only what it answers is shown. Success is never claimed from having
 * arrived here.
 */
export function PaymentReturn() {
  const raw = useSyncExternalStore<string | null | undefined>(subscribeNever, readRememberedRaw, () => undefined);
  if (raw === undefined) return <LoadingRows rows={3} />;
  const remembered = parseRemembered(raw);
  return remembered ? <Status paymentId={remembered.paymentId} invoiceId={remembered.invoiceId} /> : <Unknown />;
}

function Status({ paymentId, invoiceId }: { paymentId: string; invoiceId: string }) {
  const t = useTranslations("family.fees.paymentReturn");
  const client = useQueryClient();
  const { saver } = useDataSaver();
  // The server asks the provider once on arrival, and again only when the person asks.
  const asked = useQuery({
    queryKey: pk.confirm(paymentId),
    queryFn: () => confirmPayment(paymentId),
    retry: false,
    staleTime: Infinity,
    gcTime: 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });
  // Then the stored payment is read while it is still open (the server keeps asking the provider by itself).
  const stored = useQuery({
    queryKey: pk.status(paymentId),
    queryFn: () => fetchPayment(paymentId),
    enabled: !asked.isPending,
    gcTime: 0,
    refetchInterval: (query) => {
      const data = query.state.data;
      return data && outcomeOf(data) === "pending" && query.state.dataUpdateCount < MAX_POLLS ? scaleInterval(POLL_MS, saver) : false;
    },
  });

  const view: PaymentStatusView | undefined = asked.data && asked.dataUpdatedAt >= stored.dataUpdatedAt ? asked.data : (stored.data ?? asked.data);
  const outcome = view ? outcomeOf(view) : null;
  const gone = hasProblemCode(asked.error, "payment.not_found") || hasProblemCode(stored.error, "payment.not_found");

  useEffect(() => {
    if (gone) forgetPayment();
  }, [gone]);
  useEffect(() => {
    // Invoices and receipts changed: read them again when the person goes to them.
    if (outcome === "succeeded") void client.invalidateQueries({ queryKey: fk.family });
  }, [outcome, client]);

  if (gone) return <Unknown />;
  if (!view || !outcome) {
    if (asked.isPending || stored.isPending) {
      return (
        <p role="status" className="flex items-center gap-3 rounded-2xl bg-muted p-4">
          <Loader2Icon className="size-5 motion-safe:animate-spin" aria-hidden />
          {t("checking")}
        </p>
      );
    }
    return (
      <div className="flex flex-col gap-3">
        <ErrorNotice message={errorMessage(asked.error ?? stored.error, t("loadFailed"))} onRetry={() => void asked.refetch()} />
        <Links invoiceId={invoiceId} />
      </div>
    );
  }

  return (
    <ReturnOutcome
      view={view}
      invoiceId={invoiceId}
      error={asked.isError ? errorMessage(asked.error, t("loadFailed")) : null}
      checking={asked.isFetching}
      onCheck={() => void asked.refetch()}
    />
  );
}

/** What the server says the payment is, in words. The heading comes from the stored status alone. */
export function ReturnOutcome({
  view,
  invoiceId,
  error,
  checking,
  onCheck,
}: {
  view: PaymentStatusView;
  invoiceId: string;
  error: string | null;
  checking: boolean;
  onCheck: () => void;
}) {
  const t = useTranslations("family.fees.paymentReturn");
  const outcome = outcomeOf(view);
  const Icon = ICONS[outcome];
  return (
    <div className="flex flex-col gap-4">
      {error ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-4 text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
      <Card className="shadow-none">
        <CardContent className="flex flex-col items-center gap-3 py-8 text-center" data-testid={`payment-${outcome}`}>
          <span aria-hidden className="grid size-14 place-items-center rounded-2xl bg-accent">
            <Icon className={cn("size-7", outcome === "succeeded" ? "text-primary" : "text-foreground")} />
          </span>
          <div role="status" className="flex flex-col gap-2">
            <h2 className="text-xl font-bold">{t(`${outcome}.title`)}</h2>
            <p className="max-w-md text-muted-foreground">{t(`${outcome}.body`)}</p>
          </div>
          {view.amountMinor === undefined ? null : (
            <p className="text-sm">
              {t("amountOfPayment")} <Money minor={view.amountMinor} currency={view.currencyCode} className="font-bold" />
            </p>
          )}
          {outcome === "pending" || outcome === "failed" || outcome === "cancelled" ? (
            <Button variant="outline" className="min-h-11" disabled={checking} onClick={onCheck}>
              {checking ? <Loader2Icon className="size-4 motion-safe:animate-spin" aria-hidden /> : null}
              {t("checkAgain")}
            </Button>
          ) : null}
        </CardContent>
      </Card>
      <Links invoiceId={invoiceId} />
    </div>
  );
}

function Links({ invoiceId }: { invoiceId: string }) {
  const t = useTranslations("family.fees.paymentReturn");
  return (
    <div className="flex flex-wrap gap-2">
      <Button asChild className="min-h-11">
        <Link href={`/family/fees/invoices/${invoiceId}`}>{t("toInvoice")}</Link>
      </Button>
      <Button asChild variant="outline" className="min-h-11">
        <Link href="/family/fees/receipts">{t("toReceipts")}</Link>
      </Button>
    </div>
  );
}

/** Another tab, a cleared browser or another account: the page does not guess. The invoices show what the server recorded. */
function Unknown() {
  const t = useTranslations("family.fees.paymentReturn");
  return (
    <Card className="shadow-none">
      <CardContent className="flex flex-col items-center gap-3 py-8 text-center" data-testid="payment-unknown">
        <span aria-hidden className="grid size-14 place-items-center rounded-2xl bg-accent">
          <CircleHelpIcon className="size-7" />
        </span>
        <div role="status" className="flex flex-col gap-2">
          <h2 className="text-xl font-bold">{t("unknown.title")}</h2>
          <p className="max-w-md text-muted-foreground">{t("unknown.body")}</p>
        </div>
        <div className="flex flex-wrap justify-center gap-2">
          <Button asChild className="min-h-11">
            <Link href="/family/fees">{t("toFees")}</Link>
          </Button>
          <Button asChild variant="outline" className="min-h-11">
            <Link href="/family/fees/receipts">{t("toReceipts")}</Link>
          </Button>
        </div>
      </CardContent>
    </Card>
  );
}
