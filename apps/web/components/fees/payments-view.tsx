"use client";

import { BanknoteIcon, PlusIcon, XIcon } from "lucide-react";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { isUuid } from "@/lib/feed/ids";
import { canRecordPayments } from "@/lib/fees/access";
import { fetchManualPayments, fk, MANUAL_STATUSES, type ManualPayment, type ManualPaymentStatus } from "@/lib/fees/queries";
import { ListBody, Money, PaymentStatusBadge, useFeeList } from "./fees-ui";

/**
 * Cash, cheques and deposit slips recorded at the school. It opens on the ones that wait for verification (the queue); the
 * other states are a filter. A student, when the address names one, is an id only.
 */
export function PaymentsView() {
  const t = useTranslations("school.fees.payments");
  const ts = useTranslations("school.fees.paymentStatus");
  const tm = useTranslations("school.fees.methods");
  const { school, permissions } = useSchool();
  const format = useFormatDate();
  const params = useSearchParams();
  const studentParam = params.get("studentId");
  const [studentId, setStudentId] = useState(isUuid(studentParam) ? studentParam : "");
  const [status, setStatus] = useState<ManualPaymentStatus | "">("PENDING");
  const base = `/s/${school.slug}/fees`;

  const filters = { ...(status ? { status } : {}), ...(studentId ? { studentId } : {}) };
  const list = useFeeList(fk.manualPayments(school.id, filters), (cursor) => fetchManualPayments(school.id, filters, cursor));
  const record = canRecordPayments(permissions) ? (
    <Button asChild>
      <Link href={`${base}/payments/new`}>
        <PlusIcon className="size-4" aria-hidden />
        {t("record")}
      </Link>
    </Button>
  ) : null;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
        {record}
      </div>
      <div className="flex flex-wrap items-end gap-3">
        <SelectField
          className="w-full sm:w-64"
          label={t("filters.status")}
          value={status}
          onChange={(value) => setStatus(value as ManualPaymentStatus | "")}
          noneLabel={t("filters.all")}
          options={MANUAL_STATUSES.map((s) => ({ value: s, label: ts(s) }))}
        />
        {studentId ? (
          <Button variant="ghost" onClick={() => setStudentId("")}>
            <XIcon className="size-4" aria-hidden />
            {t("filters.clearStudent")}
          </Button>
        ) : null}
      </div>

      <ListBody list={list} loadFailed={t("loadFailed")} empty={status === "PENDING" ? t("emptyPending") : t("empty")} emptyIcon={BanknoteIcon}>
        {(rows: ManualPayment[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.received")}</TableHead>
                  <TableHead>{t("columns.student")}</TableHead>
                  <TableHead>{t("columns.method")}</TableHead>
                  <TableHead className="text-end">{t("columns.amount")}</TableHead>
                  <TableHead>{t("columns.recordedBy")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                  <TableHead className="text-end">{t("columns.actions")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((payment) => (
                  <TableRow key={payment.id}>
                    <TableCell>{format(payment.receivedOn)}</TableCell>
                    <TableCell className="font-semibold whitespace-normal">{payment.studentName}</TableCell>
                    <TableCell className="whitespace-normal">{tm(payment.method)}</TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={payment.amountMinor} currency={payment.currencyCode} />
                    </TableCell>
                    <TableCell className="whitespace-normal">{payment.recordedByName}</TableCell>
                    <TableCell>
                      <PaymentStatusBadge status={payment.status} />
                    </TableCell>
                    <TableCell className="text-end">
                      <Button asChild size="sm" variant="outline">
                        <Link href={`${base}/payments/${payment.id}`} aria-label={t("openNamed", { name: payment.studentName })}>
                          {t("open")}
                        </Link>
                      </Button>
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
