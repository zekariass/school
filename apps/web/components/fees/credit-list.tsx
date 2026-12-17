"use client";

import { HandCoinsIcon, XIcon } from "lucide-react";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { isUuid } from "@/lib/feed/ids";
import type { CreditFlow } from "@/lib/fees/credit";
import {
  CREDIT_APPLICATION_STATUSES,
  CREDIT_RETURN_STATUSES,
  fetchCreditApplications,
  fetchCreditReturns,
  fk,
  type CreditApplication,
  type CreditApplicationStatus,
  type CreditReturn,
  type CreditReturnStatus,
  type CreditStatus,
} from "@/lib/fees/queries";
import { cn } from "@/lib/utils";
import { CreditStatusBadge, ListBody, Money, useFeeList } from "./fees-ui";

const statusesOf = (flow: CreditFlow): readonly CreditStatus[] => (flow === "application" ? CREDIT_APPLICATION_STATUSES : CREDIT_RETURN_STATUSES);

/**
 * Uses of credit on invoices and returns to families, each opening on the ones that wait for a second person (the queue). A
 * student, when the address names one, is an id only.
 */
export function CreditListView() {
  const t = useTranslations("school.fees.creditList");
  const ts = useTranslations("school.fees.creditStatus");
  const params = useSearchParams();
  const studentParam = params.get("studentId");
  const [studentId, setStudentId] = useState(isUuid(studentParam) ? studentParam : "");
  const [flow, setFlow] = useState<CreditFlow>(params.get("view") === "returns" ? "return" : "application");
  // From a student's page every state is of interest; from the tab, what waits.
  const [status, setStatus] = useState<CreditStatus | "">(studentId ? "" : "PENDING");

  function show(next: CreditFlow) {
    setFlow(next);
    // APPLIED and VERIFIED are each other's counterpart: a filter the other list does not have goes back to "waiting".
    if (status && !statusesOf(next).includes(status)) setStatus("PENDING");
  }

  return (
    <div className="flex flex-col gap-4">
      <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
      <div role="group" aria-label={t("viewLabel")} className="flex flex-wrap gap-2">
        {(["application", "return"] as const).map((id) => (
          <button
            key={id}
            type="button"
            aria-pressed={flow === id}
            onClick={() => show(id)}
            className={cn("min-h-11 rounded-full border px-4 text-sm font-medium", flow === id ? "border-primary bg-primary text-primary-foreground" : "hover:bg-accent")}
          >
            {id === "application" ? t("applications") : t("returns")}
          </button>
        ))}
      </div>
      <div className="flex flex-wrap items-end gap-3">
        <SelectField
          className="w-full sm:w-64"
          label={t("filters.status")}
          value={status}
          onChange={(value) => setStatus(value as CreditStatus | "")}
          noneLabel={t("filters.all")}
          options={statusesOf(flow).map((s) => ({ value: s, label: ts(s) }))}
        />
        {studentId ? (
          <Button variant="ghost" onClick={() => setStudentId("")}>
            <XIcon className="size-4" aria-hidden />
            {t("filters.clearStudent")}
          </Button>
        ) : null}
      </div>
      {flow === "application" ? (
        <Applications status={status as CreditApplicationStatus | ""} studentId={studentId} />
      ) : (
        <Returns status={status as CreditReturnStatus | ""} studentId={studentId} />
      )}
    </div>
  );
}

function Applications({ status, studentId }: { status: CreditApplicationStatus | ""; studentId: string }) {
  const t = useTranslations("school.fees.creditList");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const filters = { ...(status ? { status } : {}), ...(studentId ? { studentId } : {}) };
  const list = useFeeList(fk.creditApplications(school.id, filters), (cursor) => fetchCreditApplications(school.id, filters, cursor));
  const base = `/s/${school.slug}/fees`;

  return (
    <ListBody list={list} loadFailed={t("loadFailed")} empty={status === "PENDING" ? t("emptyPendingApplications") : t("empty")} emptyIcon={HandCoinsIcon}>
      {(rows: CreditApplication[]) => (
        <div className="rounded-2xl border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("columns.requested")}</TableHead>
                <TableHead>{t("columns.student")}</TableHead>
                <TableHead>{t("columns.invoice")}</TableHead>
                <TableHead className="text-end">{t("columns.amount")}</TableHead>
                <TableHead>{t("columns.requestedBy")}</TableHead>
                <TableHead>{t("columns.status")}</TableHead>
                <TableHead className="text-end">{t("columns.actions")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {rows.map((row) => (
                <TableRow key={row.id}>
                  <TableCell>{formatInstant(row.requestedAt)}</TableCell>
                  <TableCell className="font-semibold whitespace-normal">{row.studentName}</TableCell>
                  <TableCell>{row.invoiceNumber}</TableCell>
                  <TableCell className="text-end font-semibold">
                    <Money minor={row.amountMinor} currency={row.currencyCode} />
                  </TableCell>
                  <TableCell className="whitespace-normal">{row.requestedByName}</TableCell>
                  <TableCell>
                    <CreditStatusBadge status={row.status} />
                  </TableCell>
                  <TableCell className="text-end">
                    <Button asChild size="sm" variant="outline">
                      <Link href={`${base}/credit/applications/${row.id}`} aria-label={t("openUseNamed", { name: row.studentName })}>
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
  );
}

function Returns({ status, studentId }: { status: CreditReturnStatus | ""; studentId: string }) {
  const t = useTranslations("school.fees.creditList");
  const tm = useTranslations("school.fees.returnMethods");
  const { school } = useSchool();
  const format = useFormatDate();
  const filters = { ...(status ? { status } : {}), ...(studentId ? { studentId } : {}) };
  const list = useFeeList(fk.creditReturns(school.id, filters), (cursor) => fetchCreditReturns(school.id, filters, cursor));
  const base = `/s/${school.slug}/fees`;

  return (
    <ListBody list={list} loadFailed={t("loadFailed")} empty={status === "PENDING" ? t("emptyPendingReturns") : t("empty")} emptyIcon={HandCoinsIcon}>
      {(rows: CreditReturn[]) => (
        <div className="rounded-2xl border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("columns.returned")}</TableHead>
                <TableHead>{t("columns.student")}</TableHead>
                <TableHead>{t("columns.method")}</TableHead>
                <TableHead className="text-end">{t("columns.amount")}</TableHead>
                <TableHead>{t("columns.recordedBy")}</TableHead>
                <TableHead>{t("columns.status")}</TableHead>
                <TableHead className="text-end">{t("columns.actions")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {rows.map((row) => (
                <TableRow key={row.id}>
                  <TableCell>{format(row.returnedOn)}</TableCell>
                  <TableCell className="font-semibold whitespace-normal">{row.studentName}</TableCell>
                  <TableCell className="whitespace-normal">{tm(row.method)}</TableCell>
                  <TableCell className="text-end font-semibold">
                    <Money minor={row.amountMinor} currency={row.currencyCode} />
                  </TableCell>
                  <TableCell className="whitespace-normal">{row.recordedByName}</TableCell>
                  <TableCell>
                    <CreditStatusBadge status={row.status} />
                  </TableCell>
                  <TableCell className="text-end">
                    <Button asChild size="sm" variant="outline">
                      <Link href={`${base}/credit/returns/${row.id}`} aria-label={t("openReturnNamed", { name: row.studentName })}>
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
  );
}
