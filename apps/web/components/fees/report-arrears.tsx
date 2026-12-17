"use client";

import { ClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { fk } from "@/lib/fees/queries";
import { AGE_BUCKETS, BUCKET_FIELD, downloadArrearsCsv, fetchArrears, type ArrearsReport } from "@/lib/fees/reports";
import { ListBody, Money, useFeeList, useMoney } from "./fees-ui";
import { ExportButton } from "./report-parts";

/** Money still open, by age, as the API computed it: one set of totals per currency, never added together. */
export function ArrearsReportView() {
  const t = useTranslations("school.fees.reports.arrears");
  const tAge = useTranslations("school.fees.reports.age");
  const { school } = useSchool();
  const money = useMoney();
  const format = useFormatDate();
  const list = useFeeList(fk.report(school.id, "arrears"), (cursor) => fetchArrears(school.id, cursor));
  const first = list.query.data?.pages[0] as ArrearsReport | undefined;
  const base = `/s/${school.slug}/fees`;

  return (
    <div className="flex flex-col gap-4">
      <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
      {first ? <p className="text-sm font-semibold">{t("asOf", { date: format(first.asOf) })}</p> : null}
      {(first?.totals ?? []).map((totals) => (
        <div key={totals.currencyCode} className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          <StatTile icon={ClockIcon} tone="grape" value={money(totals.outstandingMinor, totals.currencyCode)} label={t("outstanding")} />
          {AGE_BUCKETS.map((bucket) => (
            <StatTile key={bucket} icon={ClockIcon} tone={bucket === "NOT_DUE" ? "sky" : "sunshine"} value={money(totals[BUCKET_FIELD[bucket]], totals.currencyCode)} label={tAge(bucket)} />
          ))}
        </div>
      ))}
      <ExportButton fetchFile={() => downloadArrearsCsv(school.id)} fileName="fee-arrears.csv" downloadsHref={`/s/${school.slug}/downloads`} />
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={ClockIcon}>
        {(rows: ArrearsReport["items"]) => (
          <div className="overflow-x-auto rounded-2xl border">
            <Table>
              <caption className="sr-only">{t("caption")}</caption>
              <TableHeader>
                <TableRow>
                  <TableHead scope="col">{t("columns.student")}</TableHead>
                  <TableHead scope="col">{t("columns.invoice")}</TableHead>
                  <TableHead scope="col">{t("columns.due")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.total")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.paid")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.open")}</TableHead>
                  <TableHead scope="col">{t("columns.age")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((row) => (
                  <TableRow key={row.invoiceId}>
                    <TableCell className="whitespace-normal">
                      <Link href={`${base}/reports/students/${row.studentId}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
                        {row.studentName}
                      </Link>
                    </TableCell>
                    <TableCell>{row.invoiceNumber}</TableCell>
                    <TableCell>{format(row.dueDate)}</TableCell>
                    <TableCell className="text-end">
                      <Money minor={row.totalMinor} currency={row.currencyCode} />
                    </TableCell>
                    <TableCell className="text-end">
                      <Money minor={row.paidMinor} currency={row.currencyCode} />
                    </TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={row.openMinor} currency={row.currencyCode} />
                    </TableCell>
                    <TableCell className="whitespace-normal">{tAge(row.bucket)}</TableCell>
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
