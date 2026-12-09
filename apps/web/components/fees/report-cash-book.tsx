"use client";

import { BanknoteIcon, CircleCheckIcon, UndoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { fk } from "@/lib/fees/queries";
import { downloadCashBookCsv, fetchCashBook, isValidPeriod, type CashBook, type Period } from "@/lib/fees/reports";
import { ListBody, Money, useFeeList, useMoney } from "./fees-ui";
import { ExportButton, PeriodFields } from "./report-parts";

/** Verified cash by the person who recorded it and by day, with its entries. A voided entry stays listed and is not counted. */
export function CashBookView() {
  const t = useTranslations("school.fees.reports.cashBook");
  const { school } = useSchool();
  const money = useMoney();
  const format = useFormatDate();
  const [period, setPeriod] = useState<Period>({ from: "", to: "" });
  const valid = isValidPeriod(period);
  // An impossible period is not asked for: the last good one stays on screen.
  const [asked, setAsked] = useState<Period>(period);
  const list = useFeeList(fk.report(school.id, "cash-book", asked), (cursor) => fetchCashBook(school.id, asked, cursor));
  const first = list.query.data?.pages[0] as CashBook | undefined;

  return (
    <div className="flex flex-col gap-4">
      <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
      <PeriodFields
        period={period}
        onChange={(next) => {
          setPeriod(next);
          if (isValidPeriod(next)) setAsked(next);
        }}
      />
      <ExportButton fetchFile={() => downloadCashBookCsv(school.id, period)} fileName="fee-cash-book.csv" disabled={!valid} />
      {first ? <p className="text-sm font-semibold">{t("period", { from: format(first.from), to: format(first.to) })}</p> : null}
      {(first?.totals ?? []).map((totals) => (
        <div key={totals.currencyCode} className="grid gap-3 sm:grid-cols-3">
          <StatTile icon={CircleCheckIcon} tone="meadow" value={money(totals.receivedMinor, totals.currencyCode)} label={t("received")} />
          <StatTile icon={UndoIcon} tone="sunshine" value={money(totals.voidedMinor, totals.currencyCode)} label={t("voided")} />
          <StatTile icon={BanknoteIcon} tone="coral" value={money(totals.returnedMinor, totals.currencyCode)} label={t("returned")} />
        </div>
      ))}
      {first && first.days.length > 0 ? (
        <section className="flex flex-col gap-2">
          <h3 className="text-lg font-bold">{t("daysTitle")}</h3>
          <div className="overflow-x-auto rounded-2xl border">
            <Table>
              <caption className="sr-only">{t("daysTitle")}</caption>
              <TableHeader>
                <TableRow>
                  <TableHead scope="col">{t("columns.date")}</TableHead>
                  <TableHead scope="col">{t("columns.recorder")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.received")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.voided")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.returned")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {first.days.map((day) => (
                  <TableRow key={`${day.date}:${day.recorderId}:${day.currencyCode}`}>
                    <TableCell>{format(day.date)}</TableCell>
                    <TableCell className="whitespace-normal">
                      {day.recorderName}
                      {day.singlePersonCount > 0 ? <span className="block text-sm text-muted-foreground">{t("singlePerson")}</span> : null}
                    </TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={day.receivedMinor} currency={day.currencyCode} />
                    </TableCell>
                    <TableCell className="text-end">
                      <Money minor={day.voidedMinor} currency={day.currencyCode} />
                    </TableCell>
                    <TableCell className="text-end">
                      <Money minor={day.returnedMinor} currency={day.currencyCode} />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        </section>
      ) : null}
      <h3 className="text-lg font-bold">{t("entriesTitle")}</h3>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={BanknoteIcon}>
        {(rows: CashBook["items"]) => (
          <div className="overflow-x-auto rounded-2xl border">
            <Table>
              <caption className="sr-only">{t("entriesTitle")}</caption>
              <TableHeader>
                <TableRow>
                  <TableHead scope="col">{t("columns.date")}</TableHead>
                  <TableHead scope="col">{t("columns.recorder")}</TableHead>
                  <TableHead scope="col">{t("columns.type")}</TableHead>
                  <TableHead scope="col">{t("columns.student")}</TableHead>
                  <TableHead scope="col">{t("columns.receipt")}</TableHead>
                  <TableHead scope="col" className="text-end">{t("columns.amount")}</TableHead>
                  <TableHead scope="col">{t("columns.status")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((entry) => (
                  <TableRow key={entry.id}>
                    <TableCell>{format(entry.date)}</TableCell>
                    <TableCell className="whitespace-normal">{entry.recorderName}</TableCell>
                    <TableCell className="whitespace-normal">{t(`entryKinds.${entry.kind}`)}</TableCell>
                    <TableCell className="whitespace-normal">{entry.studentName}</TableCell>
                    <TableCell>{entry.receiptNumber ?? ""}</TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={entry.amountMinor} currency={entry.currencyCode} />
                    </TableCell>
                    <TableCell className="whitespace-normal">
                      {t(`entryStatus.${entry.status}`)}
                      {entry.singlePerson ? <span className="block text-sm text-muted-foreground">{t("singlePerson")}</span> : null}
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
