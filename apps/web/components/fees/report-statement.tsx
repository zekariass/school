"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, BanknoteIcon, CircleCheckIcon, ClockIcon, PiggyBankIcon, ReceiptTextIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { FEES_GC_MS, fk } from "@/lib/fees/queries";
import { downloadStatementCsv, fetchStatementReport } from "@/lib/fees/reports";
import { InvoiceStatusBadge, Money, useMoney } from "./fees-ui";
import { ExportButton } from "./report-parts";

/** One student's invoices and money movements, per currency, as the API reports them; the file is the same statement. */
export function StatementReportView({ studentId }: { studentId: string }) {
  const t = useTranslations("school.fees.reports.statement");
  const tMethod = useTranslations("school.fees.methods");
  const tReturn = useTranslations("school.fees.returnMethods");
  const { school } = useSchool();
  const money = useMoney();
  const format = useFormatDate();
  const statement = useQuery({
    queryKey: fk.report(school.id, "statement", { studentId }),
    queryFn: () => fetchStatementReport(school.id, studentId),
    gcTime: FEES_GC_MS,
    retry: false,
  });

  if (statement.isPending) return <LoadingRows rows={5} />;
  if (statement.isError) return <ErrorNotice message={errorMessage(statement.error, t("loadFailed"))} onRetry={() => void statement.refetch()} />;
  const { studentName, asOf, totals, invoices, movements } = statement.data;

  return (
    <div className="flex flex-col gap-6">
      <Link href={`/s/${school.slug}/fees/reports`} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-primary underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <div className="flex flex-col gap-1">
        <h2 className="text-2xl font-bold">{t("title", { name: studentName })}</h2>
        <p className="text-sm text-muted-foreground">{t("asOf", { date: format(asOf) })}</p>
      </div>
      <ExportButton fetchFile={() => downloadStatementCsv(school.id, studentId)} fileName="fee-statement.csv" />
      {totals.map((row) => (
        <div key={row.currencyCode} className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          <StatTile icon={ReceiptTextIcon} tone="grape" value={money(row.invoicedMinor, row.currencyCode)} label={t("invoiced")} />
          <StatTile icon={CircleCheckIcon} tone="meadow" value={money(row.paidMinor, row.currencyCode)} label={t("paid")} />
          <StatTile icon={WalletIcon} tone="sky" value={money(row.outstandingMinor, row.currencyCode)} label={t("outstanding")} />
          <StatTile icon={ClockIcon} tone="sunshine" value={money(row.overdueMinor, row.currencyCode)} label={t("overdue")} />
          <StatTile icon={BanknoteIcon} tone="meadow" value={money(row.receivedMinor, row.currencyCode)} label={t("received")} />
          <StatTile icon={PiggyBankIcon} tone="grape" value={money(row.creditMinor, row.currencyCode)} label={t("credit")} />
        </div>
      ))}
      <section className="flex flex-col gap-2">
        <h3 className="text-lg font-bold">{t("invoicesTitle")}</h3>
        {invoices.length === 0 ? (
          <EmptyNotice icon={ReceiptTextIcon}>{t("noInvoices")}</EmptyNotice>
        ) : (
          <div className="overflow-x-auto rounded-2xl border">
            <Table>
              <caption className="sr-only">{t("invoicesTitle")}</caption>
              <TableHeader>
                <TableRow>
                  <TableHead scope="col">{t("columns.number")}</TableHead>
                  <TableHead scope="col">{t("columns.date")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.amount")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.paid")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.open")}</TableHead>
                  <TableHead scope="col">{t("columns.status")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {invoices.map((invoice) => (
                  <TableRow key={invoice.invoiceId}>
                    <TableCell>{invoice.number}</TableCell>
                    <TableCell>{format(invoice.issueDate)}</TableCell>
                    <TableCell className="text-end">
                      <Money minor={invoice.totalMinor} currency={invoice.currencyCode} />
                    </TableCell>
                    <TableCell className="text-end">
                      <Money minor={invoice.paidMinor} currency={invoice.currencyCode} />
                    </TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={invoice.openMinor} currency={invoice.currencyCode} />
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
      </section>
      <section className="flex flex-col gap-2">
        <h3 className="text-lg font-bold">{t("movementsTitle")}</h3>
        {movements.length === 0 ? (
          <EmptyNotice icon={BanknoteIcon}>{t("noMovements")}</EmptyNotice>
        ) : (
          <div className="overflow-x-auto rounded-2xl border">
            <Table>
              <caption className="sr-only">{t("movementsTitle")}</caption>
              <TableHeader>
                <TableRow>
                  <TableHead scope="col">{t("columns.date")}</TableHead>
                  <TableHead scope="col">{t("columns.type")}</TableHead>
                  <TableHead scope="col">{t("columns.number")}</TableHead>
                  <TableHead scope="col">{t("columns.method")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.amount")}</TableHead>
                  <TableHead scope="col">{t("columns.status")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {movements.map((movement, index) => (
                  <TableRow key={`${movement.date}:${movement.kind}:${movement.number ?? index}`}>
                    <TableCell>{format(movement.date)}</TableCell>
                    <TableCell className="whitespace-normal">{t(`kinds.${movement.kind}`)}</TableCell>
                    <TableCell>{movement.number ?? ""}</TableCell>
                    <TableCell className="whitespace-normal">
                      {movement.method ? tMethod(movement.method) : movement.returnMethod ? tReturn(movement.returnMethod) : ""}
                    </TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={movement.amountMinor} currency={movement.currencyCode} />
                    </TableCell>
                    <TableCell>{movement.voided ? t("voided") : ""}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </section>
    </div>
  );
}
