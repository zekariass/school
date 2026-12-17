"use client";

import { useQuery } from "@tanstack/react-query";
import { BanknoteIcon, CircleCheckIcon, UndoIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { errorMessage } from "@/lib/console/errors";
import { FEES_GC_MS, fk } from "@/lib/fees/queries";
import { downloadCollectionsCsv, fetchCollections, isValidPeriod, type CollectionRow, type Period } from "@/lib/fees/reports";
import { Money, useMoney } from "./fees-ui";
import { ExportButton, PeriodFields } from "./report-parts";

/** Money received by day, method and fee types. Voided receipts and credit given back are shown apart, never netted here. */
export function CollectionsReportView() {
  const t = useTranslations("school.fees.reports.collections");
  const tMethod = useTranslations("school.fees.methods");
  const tReturn = useTranslations("school.fees.returnMethods");
  const tCategory = useTranslations("school.fees.items.categories");
  const { school } = useSchool();
  const money = useMoney();
  const format = useFormatDate();
  const [period, setPeriod] = useState<Period>({ from: "", to: "" });
  const valid = isValidPeriod(period);
  const report = useQuery({
    queryKey: fk.report(school.id, "collections", period),
    queryFn: () => fetchCollections(school.id, period),
    gcTime: FEES_GC_MS,
    enabled: valid,
    retry: false,
  });

  const paidFor = (row: CollectionRow) =>
    row.keptAsCredit ? t("credit") : row.feeCategories.length === 0 ? t("notItemised") : row.feeCategories.map((c) => tCategory(c)).join(" + ");

  return (
    <div className="flex flex-col gap-4">
      <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
      <PeriodFields period={period} onChange={setPeriod} />
      <ExportButton fetchFile={() => downloadCollectionsCsv(school.id, period)} fileName="fee-collections.csv" disabled={!valid} />
      {!valid ? null : report.isPending ? (
        <LoadingRows rows={4} />
      ) : report.isError ? (
        <ErrorNotice message={errorMessage(report.error, t("loadFailed"))} onRetry={() => void report.refetch()} />
      ) : (
        <>
          <p className="text-sm font-semibold">{t("period", { from: format(report.data.from), to: format(report.data.to) })}</p>
          {report.data.totals.map((totals) => (
            <div key={totals.currencyCode} className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <StatTile icon={CircleCheckIcon} tone="meadow" value={money(totals.collectedMinor, totals.currencyCode)} label={t("collected")} />
              <StatTile icon={WalletIcon} tone="sky" value={money(totals.keptAsCreditMinor, totals.currencyCode)} label={t("keptAsCredit")} />
              <StatTile icon={UndoIcon} tone="sunshine" value={money(totals.voidedMinor, totals.currencyCode)} label={t("voided")} />
              <StatTile icon={BanknoteIcon} tone="coral" value={money(totals.returnedMinor, totals.currencyCode)} label={t("returned")} />
            </div>
          ))}
          {report.data.rows.length === 0 ? (
            <EmptyNotice icon={BanknoteIcon}>{t("empty")}</EmptyNotice>
          ) : (
            <div className="overflow-x-auto rounded-2xl border">
              <Table>
                <caption className="sr-only">{t("caption")}</caption>
                <TableHeader>
                  <TableRow>
                    <TableHead scope="col">{t("columns.date")}</TableHead>
                    <TableHead scope="col">{t("columns.method")}</TableHead>
                    <TableHead scope="col">{t("columns.types")}</TableHead>
                    <TableHead scope="col" className="text-end">{t("columns.collected")}</TableHead>
                    <TableHead scope="col" className="text-end">{t("columns.voided")}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {report.data.rows.map((row) => (
                    <TableRow key={`${row.date}:${row.method}:${row.currencyCode}:${row.keptAsCredit}:${row.feeCategories.join("+")}`}>
                      <TableCell>{format(row.date)}</TableCell>
                      <TableCell className="whitespace-normal">{tMethod(row.method)}</TableCell>
                      <TableCell className="whitespace-normal">{paidFor(row)}</TableCell>
                      <TableCell className="text-end font-semibold">
                        <Money minor={row.collectedMinor} currency={row.currencyCode} />
                      </TableCell>
                      <TableCell className="text-end">
                        <Money minor={row.voidedMinor} currency={row.currencyCode} />
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </div>
          )}
          {report.data.returns.length > 0 ? (
            <section className="flex flex-col gap-2">
              <h3 className="text-lg font-bold">{t("returnsTitle")}</h3>
              <div className="overflow-x-auto rounded-2xl border">
                <Table>
                  <caption className="sr-only">{t("returnsTitle")}</caption>
                  <TableHeader>
                    <TableRow>
                      <TableHead scope="col">{t("columns.date")}</TableHead>
                      <TableHead scope="col">{t("columns.method")}</TableHead>
                      <TableHead scope="col" className="text-end">{t("columns.returned")}</TableHead>
                      <TableHead scope="col" className="text-end">{t("columns.voided")}</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {report.data.returns.map((row) => (
                      <TableRow key={`${row.date}:${row.method}:${row.currencyCode}`}>
                        <TableCell>{format(row.date)}</TableCell>
                        <TableCell className="whitespace-normal">{tReturn(row.method)}</TableCell>
                        <TableCell className="text-end font-semibold">
                          <Money minor={row.returnedMinor} currency={row.currencyCode} />
                        </TableCell>
                        <TableCell className="text-end">
                          <Money minor={row.voidedMinor} currency={row.currencyCode} />
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </div>
            </section>
          ) : null}
        </>
      )}
    </div>
  );
}
