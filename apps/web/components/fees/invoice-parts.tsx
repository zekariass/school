"use client";

import { useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { Card, CardContent } from "@/components/ui/card";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import type { Invoice } from "@/lib/fees/queries";
import { Money } from "./fees-ui";

type Totals = Pick<Invoice, "subtotalMinor" | "discountMinor" | "totalMinor" | "paidMinor" | "balanceMinor">;

/**
 * The lines, instalments and totals of one invoice. Shared by the staff page and the guardian's: both show only what the API
 * sent (a line copies the fee item's name and price from the day it was issued; a discount is an amount, never a reason).
 */
export function InvoiceBody({
  currency,
  lines,
  installments,
  totals,
}: {
  currency: string;
  lines: Invoice["lines"];
  installments: Invoice["installments"];
  totals: Totals;
}) {
  const t = useTranslations("school.fees.invoice");
  const format = useFormatDate();
  return (
    <div className="flex flex-col gap-6">
      <section aria-labelledby="invoice-lines" className="flex flex-col gap-2">
        <h2 id="invoice-lines" className="text-lg font-bold">
          {t("lines")}
        </h2>
        <div className="rounded-2xl border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("description")}</TableHead>
                <TableHead className="text-end">{t("quantity")}</TableHead>
                <TableHead className="text-end">{t("unitAmount")}</TableHead>
                <TableHead className="text-end">{t("discount")}</TableHead>
                <TableHead className="text-end">{t("lineTotal")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {lines.map((line) => (
                <TableRow key={line.id}>
                  <TableCell className="font-medium whitespace-normal">{line.description}</TableCell>
                  <TableCell className="text-end tabular-nums">{line.quantity}</TableCell>
                  <TableCell className="text-end">
                    <Money minor={line.unitAmountMinor} currency={currency} />
                  </TableCell>
                  <TableCell className="text-end">{line.discountMinor > 0 ? <Money minor={-line.discountMinor} currency={currency} /> : "–"}</TableCell>
                  <TableCell className="text-end font-semibold">
                    <Money minor={line.totalMinor} currency={currency} />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      </section>

      <Card className="shadow-none">
        <CardContent>
          <dl className="grid grid-cols-[1fr_auto] gap-x-6 gap-y-2 text-sm sm:text-base">
            <dt className="text-muted-foreground">{t("subtotal")}</dt>
            <dd className="text-end">
              <Money minor={totals.subtotalMinor} currency={currency} />
            </dd>
            {totals.discountMinor > 0 ? (
              <>
                <dt className="text-muted-foreground">{t("discounts")}</dt>
                <dd className="text-end">
                  <Money minor={-totals.discountMinor} currency={currency} />
                </dd>
              </>
            ) : null}
            <dt className="font-semibold">{t("total")}</dt>
            <dd className="text-end font-semibold">
              <Money minor={totals.totalMinor} currency={currency} />
            </dd>
            <dt className="text-muted-foreground">{t("paid")}</dt>
            <dd className="text-end">
              <Money minor={totals.paidMinor} currency={currency} />
            </dd>
            <dt className="text-base font-bold">{t("balance")}</dt>
            <dd className="text-end text-base font-bold" data-testid="invoice-balance">
              <Money minor={totals.balanceMinor} currency={currency} />
            </dd>
          </dl>
        </CardContent>
      </Card>

      {installments.length > 0 ? (
        <section aria-labelledby="invoice-installments" className="flex flex-col gap-2">
          <h2 id="invoice-installments" className="text-lg font-bold">
            {t("installments")}
          </h2>
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("installmentNumber")}</TableHead>
                  <TableHead>{t("dueDate")}</TableHead>
                  <TableHead className="text-end">{t("amount")}</TableHead>
                  <TableHead className="text-end">{t("paid")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {installments.map((installment) => (
                  <TableRow key={installment.id}>
                    <TableCell className="tabular-nums">{installment.number}</TableCell>
                    <TableCell>{format(installment.dueDate)}</TableCell>
                    <TableCell className="text-end">
                      <Money minor={installment.amountMinor} currency={currency} />
                    </TableCell>
                    <TableCell className="text-end">
                      <Money minor={installment.paidMinor} currency={currency} />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        </section>
      ) : null}
    </div>
  );
}
