"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, BanknoteIcon, CircleCheckIcon, ClockIcon, ReceiptTextIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { canRecordPayments, canSeeFeeReports } from "@/lib/fees/access";
import { FEES_GC_MS, fetchStatement, fk } from "@/lib/fees/queries";
import { CreditPanel } from "./credit-panel";
import { InvoiceStatusBadge, Money, useMoney } from "./fees-ui";

/** Every invoice of one student of the school with the totals of the open ones (the API's numbers, not ours). */
export function StatementView({ studentId }: { studentId: string }) {
  const t = useTranslations("school.fees.statement");
  const { school, permissions } = useSchool();
  const format = useFormatDate();
  const money = useMoney();
  const statement = useQuery({
    queryKey: fk.statement(school.id, studentId),
    queryFn: () => fetchStatement(school.id, studentId),
    gcTime: FEES_GC_MS,
  });
  const base = `/s/${school.slug}/fees`;

  if (statement.isPending) return <LoadingRows rows={5} />;
  if (statement.isError) return <ErrorNotice message={errorMessage(statement.error, t("loadFailed"))} onRetry={() => void statement.refetch()} />;
  const { studentName, totals, invoices, currencyCode } = statement.data;
  const currency = currencyCode ?? invoices[0]?.currencyCode;

  return (
    <div className="flex flex-col gap-6">
      <Link href={base} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-primary underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-2xl font-bold">{t("title", { name: studentName })}</h2>
        <div className="flex flex-wrap gap-2">
          <Button asChild variant="outline">
            <Link href={`${base}/receipts?studentId=${studentId}`}>{t("receipts")}</Link>
          </Button>
          {canSeeFeeReports(permissions) ? (
            <Button asChild variant="outline">
              <Link href={`${base}/reports/students/${studentId}`}>{t("report")}</Link>
            </Button>
          ) : null}
          {canRecordPayments(permissions) ? (
            <Button asChild>
              <Link href={`${base}/payments/new?studentId=${studentId}`}>{t("recordPayment")}</Link>
            </Button>
          ) : null}
        </div>
      </div>
      {currency ? (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <StatTile icon={ReceiptTextIcon} tone="grape" value={money(totals.totalMinor, currency)} label={t("totals.total")} testId="statement-total" />
          <StatTile icon={CircleCheckIcon} tone="meadow" value={money(totals.paidMinor, currency)} label={t("totals.paid")} testId="statement-paid" />
          <StatTile icon={WalletIcon} tone="sky" value={money(totals.balanceMinor, currency)} label={t("totals.balance")} testId="statement-balance" />
          <StatTile icon={ClockIcon} tone="sunshine" value={money(totals.overdueMinor, currency)} label={t("totals.overdue")} testId="statement-overdue" />
        </div>
      ) : null}
      {invoices.length === 0 ? (
        <EmptyNotice icon={BanknoteIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <div className="rounded-2xl border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("columns.number")}</TableHead>
                <TableHead>{t("columns.issued")}</TableHead>
                <TableHead>{t("columns.due")}</TableHead>
                <TableHead className="text-end">{t("columns.total")}</TableHead>
                <TableHead className="text-end">{t("columns.paid")}</TableHead>
                <TableHead className="text-end">{t("columns.balance")}</TableHead>
                <TableHead>{t("columns.status")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {invoices.map((invoice) => (
                <TableRow key={invoice.id}>
                  <TableCell>
                    <Link href={`${base}/invoices/${invoice.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
                      {invoice.number}
                    </Link>
                  </TableCell>
                  <TableCell>{format(invoice.issueDate)}</TableCell>
                  <TableCell>{format(invoice.dueDate)}</TableCell>
                  <TableCell className="text-end">
                    <Money minor={invoice.totalMinor} currency={invoice.currencyCode} />
                  </TableCell>
                  <TableCell className="text-end">
                    <Money minor={invoice.paidMinor} currency={invoice.currencyCode} />
                  </TableCell>
                  <TableCell className="text-end font-semibold">
                    <Money minor={invoice.balanceMinor} currency={invoice.currencyCode} />
                  </TableCell>
                  <TableCell>
                    <InvoiceStatusBadge status={invoice.status} />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
      <CreditPanel studentId={studentId} />
    </div>
  );
}
