"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, ReceiptTextIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { StatTile } from "@/components/school/stat-tile";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { childShortName } from "@/lib/family/names";
import { familyKeys, fetchMyChildren } from "@/lib/family/queries";
import { FEES_GC_MS, fetchFamilyBalances, fetchFamilyInvoice, fetchFamilyInvoices, fk, type ChildBalance, type GuardianInvoice } from "@/lib/fees/queries";
import { balanceHasOverdue, totalsByCurrency } from "@/lib/fees/view";
import { cn } from "@/lib/utils";
import { useFamilyCredits } from "./family-credit";
import { InvoiceStatusBadge, ListBody, Money, useFeeList, useMoney } from "./fees-ui";
import { InvoiceBody } from "./invoice-parts";
import { PayInvoice } from "./pay-invoice";
import { ChipCheck } from "@/components/ui/chip";

/**
 * A guardian's view of what their children's schools have billed (`GET /me/fees/...`): what is open per child, then the
 * invoices, newest first. Only what the API returns is shown: a child whose link is restricted, or whose school has fees
 * off, simply is not there; a discount is an amount, never its reason. Paying is on the invoice's page (`PayInvoice`).
 */
export function FamilyFees() {
  const t = useTranslations("family.fees");
  const money = useMoney();
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren });
  const balances = useQuery({ queryKey: fk.familyBalances, queryFn: fetchFamilyBalances, gcTime: FEES_GC_MS });
  const [picked, setPicked] = useState<string | null>(null);
  const kids = (children.data?.children ?? []).filter((c) => c.permissions.canViewFees);
  const selected = kids.length > 1 ? picked : null;
  const list = useFeeList(fk.familyInvoices(selected ?? undefined), (cursor) => fetchFamilyInvoices(selected ?? undefined, cursor));
  const format = useFormatDate();
  // The way to the credit appears only once the API answered that a child has one.
  const credits = useFamilyCredits();

  const totals = balances.data ? totalsByCurrency(balances.data) : [];

  return (
    <section aria-labelledby="family-fees-title" className="flex flex-col gap-6" data-testid="family-fees">
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex flex-col gap-1">
          <h1 id="family-fees-title" className="text-3xl font-bold">
            {t("title")}
          </h1>
          <p className="text-muted-foreground">{t("subtitle")}</p>
        </div>
        <div className="flex flex-wrap gap-x-4">
          {credits.data && credits.data.length > 0 ? (
            <Link href="/family/fees/credits" className="inline-flex min-h-11 items-center gap-2 font-semibold text-brand underline-offset-4 hover:underline">
              <WalletIcon className="size-4" aria-hidden />
              {t("credit.link")}
            </Link>
          ) : null}
          <Link href="/family/fees/receipts" className="inline-flex min-h-11 items-center gap-2 font-semibold text-brand underline-offset-4 hover:underline">
            <ReceiptTextIcon className="size-4" aria-hidden />
            {t("receipts")}
          </Link>
        </div>
      </header>

      <div className="flex flex-col gap-3">
        <h2 className="text-title2">{t("open")}</h2>
        {balances.isPending ? (
          <LoadingRows rows={2} />
        ) : balances.isError ? (
          <ErrorNotice message={errorMessage(balances.error, t("loadFailed"))} onRetry={() => void balances.refetch()} />
        ) : balances.data.length === 0 ? (
          <EmptyNotice icon={WalletIcon}>{t("nothingOpen")}</EmptyNotice>
        ) : (
          <>
            {balances.data.length > 1 ? (
              <div className="grid gap-3 sm:grid-cols-2">
                {totals.map((row) => (
                  <StatTile key={row.currencyCode} icon={WalletIcon} tone="grape" value={money(row.outstandingMinor, row.currencyCode)} label={t("totalOpen")} testId={`family-total-${row.currencyCode}`} />
                ))}
              </div>
            ) : null}
            <ul className="grid gap-3 md:grid-cols-2">
              {balances.data.map((balance) => (
                <li key={`${balance.studentId}-${balance.schoolId}`}>
                  <BalanceCard balance={balance} />
                </li>
              ))}
            </ul>
          </>
        )}
      </div>

      <div className="flex flex-col gap-3">
        <h2 className="text-title2">{t("invoices")}</h2>
        {kids.length > 1 ? (
          <div role="group" aria-label={t("filter")} className="flex flex-wrap gap-2">
            <Chip active={selected === null} onClick={() => setPicked(null)}>
              {t("allChildren")}
            </Chip>
            {kids.map((child) => (
              <Chip key={child.studentId} active={selected === child.studentId} onClick={() => setPicked(child.studentId)}>
                {childShortName(child, kids)}
              </Chip>
            ))}
          </div>
        ) : null}
        <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={ReceiptTextIcon}>
          {(rows: GuardianInvoice[]) => (
            <ul className="flex flex-col gap-2">
              {rows.map((invoice) => (
                <li key={invoice.id}>
                  <Link href={`/family/fees/invoices/${invoice.id}`} className="block rounded-lg outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background">
                    <Card className="shadow-none transition-colors hover:bg-muted/50">
                      <CardContent className="flex flex-wrap items-center justify-between gap-3">
                        <div className="min-w-0">
                          <p className="font-semibold">
                            {invoice.studentName} <span className="font-normal text-muted-foreground">· {invoice.number}</span>
                          </p>
                          <p className="text-sm text-muted-foreground">
                            {invoice.schoolName} · {t("due", { date: format(invoice.dueDate) })}
                          </p>
                        </div>
                        <div className="flex items-center gap-3">
                          <div className="text-end">
                            <Money minor={invoice.balanceMinor} currency={invoice.currencyCode} className="block font-bold" />
                            <span className="text-xs text-muted-foreground">{t("ofTotal", { total: money(invoice.totalMinor, invoice.currencyCode) })}</span>
                          </div>
                          <InvoiceStatusBadge status={invoice.status} />
                        </div>
                      </CardContent>
                    </Card>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </ListBody>
      </div>
    </section>
  );
}

function BalanceCard({ balance }: { balance: ChildBalance }) {
  const t = useTranslations("family.fees");
  const format = useFormatDate();
  return (
    <Card className="h-full shadow-none">
      <CardContent className="flex h-full flex-col gap-2">
        <div>
          <h3 className="text-heading">{balance.studentName}</h3>
          <p className="text-sm text-muted-foreground">{balance.schoolName}</p>
        </div>
        <p className="text-2xl font-extrabold tabular-nums" data-testid={`family-balance-${balance.studentId}`}>
          <Money minor={balance.outstandingMinor} currency={balance.currencyCode} />
        </p>
        <p className="text-sm text-muted-foreground">
          {balance.nextDueDate ? t("nextDue", { date: format(balance.nextDueDate) }) : t("noDueDate")}
          {balanceHasOverdue(balance) ? ` · ${t("pastDue")}` : ""}
        </p>
      </CardContent>
    </Card>
  );
}

function Chip({ active, onClick, children }: { active: boolean; onClick: () => void; children: React.ReactNode }) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", active ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
    >
      <ChipCheck selected={active} />
      {children}
    </button>
  );
}

/** One invoice of a guardian's child: lines, instalments and totals (the API's, with no discount reason). */
export function FamilyInvoice({ invoiceId }: { invoiceId: string }) {
  const t = useTranslations("family.fees");
  const format = useFormatDate();
  const invoice = useQuery({ queryKey: fk.familyInvoice(invoiceId), queryFn: () => fetchFamilyInvoice(invoiceId), gcTime: FEES_GC_MS });

  if (invoice.isPending) return <LoadingRows rows={5} />;
  if (invoice.isError) {
    return <ErrorNotice message={errorMessage(invoice.error, t("invoiceFailed"))} onRetry={() => void invoice.refetch()} />;
  }
  const data = invoice.data;
  return (
    <section aria-labelledby="family-invoice-title" className="flex flex-col gap-6" data-testid="family-invoice">
      <Link href="/family/fees" className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-brand underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <header className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h1 id="family-invoice-title" className="text-2xl font-bold">
            {t("invoiceTitle", { number: data.number })}
          </h1>
          <p className="text-muted-foreground">
            {data.studentName} · {data.schoolName}
          </p>
          <p className="text-sm text-muted-foreground">
            {t("issued", { date: format(data.issueDate) })} · {t("due", { date: format(data.dueDate) })}
          </p>
        </div>
        <InvoiceStatusBadge status={data.status} />
      </header>
      <PayInvoice invoice={data} />
      <InvoiceBody currency={data.currencyCode} lines={data.lines} installments={data.installments} totals={data} />
      <Link href="/family/fees/receipts" className="inline-flex min-h-11 items-center self-start font-semibold text-brand underline-offset-4 hover:underline">
        {t("receipts")}
      </Link>
    </section>
  );
}
