"use client";

import { ReceiptTextIcon, XIcon } from "lucide-react";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { isUuid } from "@/lib/feed/ids";
import { fetchInvoices, fk, INVOICE_STATUSES, type InvoiceFilters, type InvoiceStatus, type InvoiceSummary } from "@/lib/fees/queries";
import { InvoiceStatusBadge, ListBody, Money, useFeeList } from "./fees-ui";
import { StudentSelect } from "./student-select";

/** The school's invoices, newest first, by student, status, run or due date. The run comes from the address (an id only). */
export function InvoicesView() {
  const t = useTranslations("school.fees.invoices");
  const ts = useTranslations("school.fees.invoiceStatus");
  const { school } = useSchool();
  const format = useFormatDate();
  const params = useSearchParams();
  const runParam = params.get("runId");
  const [runId, setRunId] = useState(isUuid(runParam) ? runParam : "");
  const [status, setStatus] = useState("");
  const [dueFrom, setDueFrom] = useState("");
  const [dueTo, setDueTo] = useState("");
  const [student, setStudent] = useState<{ id: string; name: string } | null>(null);
  const base = `/s/${school.slug}/fees`;

  const filters: InvoiceFilters = {
    ...(runId ? { runId } : {}),
    ...(status ? { status: status as InvoiceStatus } : {}),
    ...(dueFrom ? { dueFrom } : {}),
    ...(dueTo ? { dueTo } : {}),
    ...(student ? { studentId: student.id } : {}),
  };
  const list = useFeeList(fk.invoices(school.id, filters), (cursor) => fetchInvoices(school.id, filters, cursor));
  const filtered = Object.keys(filters).length > 0;

  return (
    <div className="flex flex-col gap-4">
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <SelectField
          label={t("filters.status")}
          value={status}
          onChange={setStatus}
          noneLabel={t("filters.allStatuses")}
          options={INVOICE_STATUSES.map((s) => ({ value: s, label: ts(s) }))}
        />
        <FormField label={t("filters.dueFrom")}>{(props) => <Input {...props} type="date" value={dueFrom} onChange={(e) => setDueFrom(e.target.value)} />}</FormField>
        <FormField label={t("filters.dueTo")}>{(props) => <Input {...props} type="date" value={dueTo} onChange={(e) => setDueTo(e.target.value)} />}</FormField>
        <div className="empty:hidden sm:col-span-2 lg:col-span-1">
          <StudentSelect label={t("filters.student")} value={student} onChange={setStudent} hideWhenRefused />
        </div>
      </div>
      {runId ? (
        <p className="flex flex-wrap items-center gap-2 text-sm">
          <span className="rounded-full bg-accent px-3 py-1 font-semibold text-accent-foreground">{t("filters.ofRun")}</span>
          <Button size="sm" variant="ghost" onClick={() => setRunId("")}>
            <XIcon className="size-4" aria-hidden />
            {t("filters.clearRun")}
          </Button>
        </p>
      ) : null}
      {student ? (
        <p>
          <Link href={`${base}/students/${student.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
            {t("statementOf", { name: student.name })}
          </Link>
        </p>
      ) : null}

      <ListBody list={list} loadFailed={t("loadFailed")} empty={filtered ? t("emptyFiltered") : t("empty")} emptyIcon={ReceiptTextIcon}>
        {(rows: InvoiceSummary[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.number")}</TableHead>
                  <TableHead>{t("columns.student")}</TableHead>
                  <TableHead>{t("columns.due")}</TableHead>
                  <TableHead className="text-end">{t("columns.total")}</TableHead>
                  <TableHead className="text-end">{t("columns.balance")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((invoice) => (
                  <TableRow key={invoice.id}>
                    <TableCell>
                      <Link href={`${base}/invoices/${invoice.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
                        {invoice.number}
                      </Link>
                    </TableCell>
                    <TableCell className="whitespace-normal">
                      <Link href={`${base}/students/${invoice.studentId}`} className="inline-flex min-h-11 items-center underline-offset-4 hover:underline">
                        {invoice.studentName}
                      </Link>
                    </TableCell>
                    <TableCell>{format(invoice.dueDate)}</TableCell>
                    <TableCell className="text-end">
                      <Money minor={invoice.totalMinor} currency={invoice.currencyCode} />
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
      </ListBody>
    </div>
  );
}
