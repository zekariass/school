"use client";

import { useQuery } from "@tanstack/react-query";
import { HandCoinsIcon, Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { canRecordPayments } from "@/lib/fees/access";
import { freeBalances } from "@/lib/fees/credit";
import { FEES_GC_MS, fetchCredit, fk, type Credit } from "@/lib/fees/queries";
import { ReturnCreditDialog, UseCreditDialog } from "./credit-dialogs";
import { Money, useMoney } from "./fees-ui";

const LINK = "inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline";

/**
 * A student's credit at the school (money received above what was asked): the API's balance per currency, what waits for a
 * second person and what is free, and the latest movements. A bursar asks to pay an invoice from it or records money handed
 * back; both buttons appear only while the API says something is free.
 */
export function CreditPanel({ studentId }: { studentId: string }) {
  const t = useTranslations("school.fees.credit");
  const tUse = useTranslations("school.fees.useCredit");
  const tReturn = useTranslations("school.fees.returnCredit");
  const { school, permissions } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const money = useMoney();
  const [dialog, setDialog] = useState<"use" | "return" | null>(null);
  const credit = useQuery({ queryKey: fk.credit(school.id, studentId), queryFn: () => fetchCredit(school.id, studentId), gcTime: FEES_GC_MS });
  const base = `/s/${school.slug}/fees`;
  const offered = canRecordPayments(permissions) && freeBalances(credit.data?.balances ?? []).length > 0;

  return (
    <section aria-labelledby="student-credit" className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 id="student-credit" className="text-lg font-bold">
          {t("title")}
        </h3>
        <Link href={`${base}/credit?studentId=${studentId}`} className={LINK}>
          {t("history")}
        </Link>
      </div>
      {!credit.data ? (
        credit.isError ? (
          <ErrorNotice message={errorMessage(credit.error, t("loadFailed"))} onRetry={() => void credit.refetch()} />
        ) : (
          <LoadingRows rows={1} />
        )
      ) : credit.data.entries.length === 0 && credit.data.balances.length === 0 ? (
        <p role="status" className="text-sm text-muted-foreground">
          {t("none")}
        </p>
      ) : (
        <Card className="shadow-none">
          <CardContent className="flex flex-col gap-3">
            {credit.data.balances.map((balance) => (
              <div key={balance.currencyCode}>
                <p className="text-xl font-extrabold tabular-nums" data-testid="credit-balance">
                  {t("balance", { amount: money(balance.balanceMinor, balance.currencyCode) })}
                </p>
                {balance.pendingMinor ? <p className="text-sm text-muted-foreground">{t("pending", { amount: money(balance.pendingMinor, balance.currencyCode) })}</p> : null}
                {balance.availableMinor !== undefined ? (
                  <p className="text-sm text-muted-foreground">{t("available", { amount: money(balance.availableMinor, balance.currencyCode) })}</p>
                ) : null}
              </div>
            ))}
            <p className="text-sm text-muted-foreground">{t("intro")}</p>
            {offered ? (
              <div className="flex flex-wrap gap-2">
                <Button onClick={() => setDialog("use")}>
                  <HandCoinsIcon className="size-4" aria-hidden />
                  {tUse("action")}
                </Button>
                <Button variant="outline" onClick={() => setDialog("return")}>
                  <Undo2Icon className="size-4" aria-hidden />
                  {tReturn("action")}
                </Button>
              </div>
            ) : null}
            <Movements entries={credit.data.entries} base={base} formatInstant={formatInstant} />
          </CardContent>
        </Card>
      )}
      {dialog === "use" ? <UseCreditDialog studentId={studentId} onClose={() => setDialog(null)} /> : null}
      {dialog === "return" ? <ReturnCreditDialog studentId={studentId} onClose={() => setDialog(null)} /> : null}
    </section>
  );
}

function Movements({ entries, base, formatInstant }: { entries: Credit["entries"]; base: string; formatInstant: (instant: string) => string }) {
  const t = useTranslations("school.fees.credit");
  return (
    <ul className="flex flex-col divide-y">
      {entries.map((entry) => (
        <li key={entry.id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
          <span className="flex flex-wrap items-center gap-x-3">
            <span>
              {t(`kinds.${entry.kind}`)} · {formatInstant(entry.createdAt)}
            </span>
            {entry.creditApplicationId ? (
              <Link href={`${base}/credit/applications/${entry.creditApplicationId}`} className={LINK}>
                {t("openUse")}
              </Link>
            ) : null}
            {entry.creditReturnId ? (
              <Link href={`${base}/credit/returns/${entry.creditReturnId}`} className={LINK}>
                {t("openReturn")}
              </Link>
            ) : null}
            {entry.invoiceId ? (
              <Link href={`${base}/invoices/${entry.invoiceId}`} className={LINK}>
                {entry.invoiceNumber ? t("openInvoiceNumbered", { number: entry.invoiceNumber }) : t("openInvoice")}
              </Link>
            ) : null}
          </span>
          <Money minor={entry.amountMinor} currency={entry.currencyCode} className="font-semibold" />
        </li>
      ))}
    </ul>
  );
}
