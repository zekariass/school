"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { FEES_GC_MS, fetchFamilyCredits, fk, type GuardianCredit } from "@/lib/fees/queries";
import { Money, useMoney } from "./fees-ui";

const LINK = "inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline";

export function useFamilyCredits(studentId?: string) {
  return useQuery({ queryKey: fk.familyCredits(studentId), queryFn: () => fetchFamilyCredits(studentId), gcTime: FEES_GC_MS, retry: false });
}

/**
 * The credit a school holds for a guardian's child and what happened to it (`GET /me/fees/credits`): the API's balance and
 * movements, nothing added up here. No staff name, reference or reason is sent, and a request that waits is not shown.
 */
export function FamilyCredits({ studentId }: { studentId?: string }) {
  const t = useTranslations("family.fees.credit");
  const tf = useTranslations("family.fees");
  const credits = useFamilyCredits(studentId);

  return (
    <section aria-labelledby="family-credit-title" className="flex flex-col gap-4" data-testid="family-credit">
      <Link href="/family/fees" className={`${LINK} gap-2 self-start`}>
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {tf("back")}
      </Link>
      <header className="flex flex-col gap-1">
        <h1 id="family-credit-title" className="text-3xl font-bold">
          {t("title")}
        </h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {credits.isPending ? (
        <LoadingRows rows={3} />
      ) : credits.isError ? (
        <ErrorNotice message={errorMessage(credits.error, t("loadFailed"))} onRetry={() => void credits.refetch()} />
      ) : credits.data.length === 0 ? (
        <EmptyNotice icon={WalletIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <>
          {credits.data.map((account) => (
            <Account key={`${account.studentId}-${account.schoolId}-${account.currencyCode}`} account={account} />
          ))}
          <p className="text-sm text-muted-foreground">{t("help")}</p>
        </>
      )}
    </section>
  );
}

function Account({ account }: { account: GuardianCredit }) {
  const t = useTranslations("family.fees.credit");
  const tm = useTranslations("school.fees.returnMethods");
  const format = useFormatDate();
  const formatInstant = useFormatInstant();
  const money = useMoney();

  return (
    <Card className="shadow-none">
      <CardContent className="flex flex-col gap-3">
        <div>
          <h2 className="text-lg font-bold">{account.studentName}</h2>
          <p className="text-sm text-muted-foreground">{account.schoolName}</p>
        </div>
        <p className="text-2xl font-extrabold tabular-nums">{t("balance", { amount: money(account.balanceMinor, account.currencyCode) })}</p>
        <h3 className="text-sm font-semibold">{t("history")}</h3>
        <ul className="flex flex-col divide-y">
          {account.entries.map((entry) => {
            const reversed = entry.reversesId ? account.entries.find((other) => other.id === entry.reversesId) : undefined;
            return (
              <li key={entry.id} className="flex flex-wrap items-start justify-between gap-2 py-2 text-sm">
                <div className="min-w-0">
                  <p className="font-semibold">{t(`kinds.${entry.kind}`)}</p>
                  <p className="text-muted-foreground">{formatInstant(entry.createdAt)}</p>
                  {reversed ? <p className="text-muted-foreground">{t("reverses", { kind: t(`kinds.${reversed.kind}`) })}</p> : null}
                  {entry.returnMethod && entry.returnedOn ? (
                    <p className="text-muted-foreground">{t("returned", { method: tm(entry.returnMethod), date: format(entry.returnedOn) })}</p>
                  ) : null}
                  {entry.invoiceId && entry.invoiceNumber ? (
                    <Link href={`/family/fees/invoices/${entry.invoiceId}`} className={LINK}>
                      {t("invoice", { number: entry.invoiceNumber })}
                    </Link>
                  ) : null}
                </div>
                <Money minor={entry.amountMinor} currency={account.currencyCode} className="font-semibold" />
              </li>
            );
          })}
        </ul>
      </CardContent>
    </Card>
  );
}
