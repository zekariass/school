"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Card, CardContent } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { FEES_GC_MS, fetchCredit, fk } from "@/lib/fees/queries";
import { Money, useMoney } from "./fees-ui";

/**
 * A student's credit at the school (money received above what was asked): the API's balance per currency and its latest
 * movements. It is shown only: applying it to an invoice or returning it is not built yet, and the panel says so.
 */
export function CreditPanel({ studentId }: { studentId: string }) {
  const t = useTranslations("school.fees.credit");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const money = useMoney();
  const credit = useQuery({ queryKey: fk.credit(school.id, studentId), queryFn: () => fetchCredit(school.id, studentId), gcTime: FEES_GC_MS });

  return (
    <section aria-labelledby="student-credit" className="flex flex-col gap-2">
      <h3 id="student-credit" className="text-lg font-bold">
        {t("title")}
      </h3>
      {credit.isPending ? (
        <LoadingRows rows={1} />
      ) : credit.isError ? (
        <ErrorNotice message={errorMessage(credit.error, t("loadFailed"))} onRetry={() => void credit.refetch()} />
      ) : credit.data.entries.length === 0 && credit.data.balances.length === 0 ? (
        <p role="status" className="text-sm text-muted-foreground">
          {t("none")}
        </p>
      ) : (
        <Card className="shadow-none">
          <CardContent className="flex flex-col gap-3">
            {credit.data.balances.map((balance) => (
              <p key={balance.currencyCode} className="text-xl font-extrabold tabular-nums" data-testid="credit-balance">
                {t("balance", { amount: money(balance.balanceMinor, balance.currencyCode) })}
              </p>
            ))}
            <p className="text-sm text-muted-foreground">{t("note")}</p>
            <ul className="flex flex-col divide-y">
              {credit.data.entries.map((entry) => (
                <li key={entry.id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
                  <span>
                    {t(`kinds.${entry.kind}`)} · {formatInstant(entry.createdAt)}
                  </span>
                  <Money minor={entry.amountMinor} currency={entry.currencyCode} className="font-semibold" />
                </li>
              ))}
            </ul>
          </CardContent>
        </Card>
      )}
    </section>
  );
}
