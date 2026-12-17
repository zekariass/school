"use client";

import { ReceiptTextIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { fk } from "@/lib/fees/queries";
import { downloadRegisterCsv, fetchReceiptRegister, type ReceiptRegister } from "@/lib/fees/reports";
import { ListBody, Money, ReceiptStatusBadge, useFeeList, useMoney } from "./fees-ui";
import { ExportButton } from "./report-parts";

/** Every receipt number of a year in order, voided ones included; the API says whether a number is missing. */
export function RegisterReportView({ campusOnly }: { campusOnly: boolean }) {
  const t = useTranslations("school.fees.reports.register");
  const tMethod = useTranslations("school.fees.methods");
  const tVoid = useTranslations("school.fees.payment.voidReasons");
  const { school } = useSchool();
  const money = useMoney();
  const formatInstant = useFormatInstant(school.timezone);
  const [year, setYear] = useState<number | undefined>(undefined);
  const list = useFeeList(fk.report(school.id, "register", { year: year ?? null }), (cursor) => fetchReceiptRegister(school.id, year, cursor));
  const first = list.query.data?.pages[0] as ReceiptRegister | undefined;
  const base = `/s/${school.slug}/fees`;

  return (
    <div className="flex flex-col gap-4">
      <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
      {campusOnly ? <p className="text-sm font-medium">{t("campusPartial")}</p> : null}
      {first && first.years.length > 0 ? (
        <SelectField className="w-full sm:w-48" label={t("year")} value={String(first.year)} onChange={(v) => setYear(Number(v))} options={first.years.map((y) => ({ value: String(y), label: String(y) }))} />
      ) : null}
      {first && first.receipts > 0 ? (
        <>
          <p className="text-sm font-semibold">{t("summary", { count: first.receipts, voided: first.voidedReceipts, first: first.firstNumber ?? "", last: first.lastNumber ?? "" })}</p>
          {first.totals.map((totals) => (
            <p key={totals.currencyCode} className="text-sm">
              {t("totals", { issued: money(totals.issuedMinor, totals.currencyCode), voided: money(totals.voidedMinor, totals.currencyCode) })}
            </p>
          ))}
          {first.missingNumbers === 0 ? <p className="text-sm text-muted-foreground">{t("complete")}</p> : null}
          {first.missingNumbers != null && first.missingNumbers !== 0 ? (
            <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              {t("missing", { count: first.missingNumbers })}
            </p>
          ) : null}
          <ExportButton fetchFile={() => downloadRegisterCsv(school.id, first.year)} fileName={`fee-receipts-${first.year}.csv`} downloadsHref={`/s/${school.slug}/downloads`} />
        </>
      ) : null}
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={ReceiptTextIcon}>
        {(rows: ReceiptRegister["items"]) => (
          <div className="overflow-x-auto rounded-2xl border">
            <Table>
              <caption className="sr-only">{t("caption")}</caption>
              <TableHeader>
                <TableRow>
                  <TableHead scope="col">{t("columns.number")}</TableHead>
                  <TableHead scope="col">{t("columns.issued")}</TableHead>
                  <TableHead scope="col">{t("columns.student")}</TableHead>
                  <TableHead scope="col">{t("columns.method")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.amount")}</TableHead>
                  <TableHead scope="col">{t("columns.status")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((row) => (
                  <TableRow key={row.receiptId}>
                    <TableCell>{row.number}</TableCell>
                    <TableCell>{formatInstant(row.issuedAt)}</TableCell>
                    <TableCell className="whitespace-normal">
                      <Link href={`${base}/reports/students/${row.studentId}`} className="inline-flex min-h-11 items-center underline-offset-4 hover:underline">
                        {row.studentName}
                      </Link>
                    </TableCell>
                    <TableCell className="whitespace-normal">{tMethod(row.method)}</TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={row.amountMinor} currency={row.currencyCode} />
                    </TableCell>
                    <TableCell className="whitespace-normal">
                      <ReceiptStatusBadge status={row.status} />
                      {row.voidReasonCode ? <span className="block text-sm text-muted-foreground">{tVoid(row.voidReasonCode)}</span> : null}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
    </div>
  );
}
