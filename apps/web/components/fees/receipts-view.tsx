"use client";

import { ReceiptTextIcon, XIcon } from "lucide-react";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { isUuid } from "@/lib/feed/ids";
import { fetchReceipts, fk, RECEIPT_STATUSES, type Receipt, type ReceiptStatus } from "@/lib/fees/queries";
import { ListBody, Money, ReceiptStatusBadge, useFeeList } from "./fees-ui";

/** The school's receipts, newest first (voided ones stay listed). A student named in the address is an id only. */
export function ReceiptsView() {
  const t = useTranslations("school.fees.receipts");
  const ts = useTranslations("school.fees.receiptStatus");
  const tm = useTranslations("school.fees.methods");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const params = useSearchParams();
  const studentParam = params.get("studentId");
  const [studentId, setStudentId] = useState(isUuid(studentParam) ? studentParam : "");
  const [status, setStatus] = useState<ReceiptStatus | "">("");
  const base = `/s/${school.slug}/fees`;

  const filters = { ...(status ? { status } : {}), ...(studentId ? { studentId } : {}) };
  const list = useFeeList(fk.receipts(school.id, filters), (cursor) => fetchReceipts(school.id, filters, cursor));

  return (
    <div className="flex flex-col gap-4">
      <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
      <div className="flex flex-wrap items-end gap-3">
        <SelectField
          className="w-full sm:w-64"
          label={t("filters.status")}
          value={status}
          onChange={(value) => setStatus(value as ReceiptStatus | "")}
          noneLabel={t("filters.all")}
          options={RECEIPT_STATUSES.map((s) => ({ value: s, label: ts(s) }))}
        />
        {studentId ? (
          <Button variant="ghost" onClick={() => setStudentId("")}>
            <XIcon className="size-4" aria-hidden />
            {t("filters.clearStudent")}
          </Button>
        ) : null}
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={ReceiptTextIcon}>
        {(rows: Receipt[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.number")}</TableHead>
                  <TableHead>{t("columns.issued")}</TableHead>
                  <TableHead>{t("columns.student")}</TableHead>
                  <TableHead>{t("columns.method")}</TableHead>
                  <TableHead className="text-end">{t("columns.amount")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((receipt) => (
                  <TableRow key={receipt.id}>
                    <TableCell>
                      <Link href={`${base}/receipts/${receipt.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
                        {receipt.number}
                      </Link>
                    </TableCell>
                    <TableCell>{formatInstant(receipt.issuedAt)}</TableCell>
                    <TableCell className="whitespace-normal">
                      <Link href={`${base}/students/${receipt.studentId}`} className="inline-flex min-h-11 items-center underline-offset-4 hover:underline">
                        {receipt.studentName}
                      </Link>
                    </TableCell>
                    <TableCell className="whitespace-normal">{tm(receipt.method)}</TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={receipt.amountMinor} currency={receipt.currencyCode} />
                    </TableCell>
                    <TableCell>
                      <ReceiptStatusBadge status={receipt.status} />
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
