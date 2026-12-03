"use client";

import { useTranslations } from "next-intl";
import { Card, CardContent } from "@/components/ui/card";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import type { ReceiptLine } from "@/lib/fees/queries";
import { Money } from "./fees-ui";

/**
 * What a receipt paid, shared by the staff and the guardian pages: the API's lines (an amount on an invoice or an
 * instalment, or the credit kept) and the API's totals. Nothing is added up here. A guardian's invoice links go to their own
 * invoice pages; the caller says where.
 */
export function ReceiptBody({
  currency,
  lines,
  amountMinor,
  allocatedMinor,
  creditMinor,
  invoiceHref,
}: {
  currency: string;
  lines: ReceiptLine[];
  amountMinor: number;
  allocatedMinor: number;
  creditMinor: number;
  invoiceHref: (invoiceId: string) => string;
}) {
  const t = useTranslations("school.fees.receipt");
  return (
    <div className="flex flex-col gap-4">
      <div className="rounded-2xl border">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("line")}</TableHead>
              <TableHead className="text-end">{t("amount")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {lines.map((line, index) => (
              <TableRow key={index}>
                <TableCell className="font-medium whitespace-normal">
                  {line.type === "CREDIT" ? (
                    t("creditLine")
                  ) : (
                    <Link href={invoiceHref(line.invoiceId ?? "")} className="inline-flex min-h-11 items-center underline-offset-4 hover:underline">
                      {line.installmentNo
                        ? t("installmentLine", { number: line.invoiceNumber ?? "", installment: line.installmentNo })
                        : t("invoiceLine", { number: line.invoiceNumber ?? "" })}
                    </Link>
                  )}
                </TableCell>
                <TableCell className="text-end font-semibold">
                  <Money minor={line.amountMinor} currency={currency} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      <Card className="shadow-none">
        <CardContent>
          <dl className="grid grid-cols-[1fr_auto] gap-x-6 gap-y-2 text-sm sm:text-base">
            <dt className="text-muted-foreground">{t("allocated")}</dt>
            <dd className="text-end">
              <Money minor={allocatedMinor} currency={currency} />
            </dd>
            {creditMinor > 0 ? (
              <>
                <dt className="text-muted-foreground">{t("credit")}</dt>
                <dd className="text-end">
                  <Money minor={creditMinor} currency={currency} />
                </dd>
              </>
            ) : null}
            <dt className="text-base font-bold">{t("received")}</dt>
            <dd className="text-end text-base font-bold" data-testid="receipt-amount">
              <Money minor={amountMinor} currency={currency} />
            </dd>
          </dl>
        </CardContent>
      </Card>
    </div>
  );
}
