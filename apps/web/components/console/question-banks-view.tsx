"use client";

import { useQuery } from "@tanstack/react-query";
import { GlobeIcon, LibraryIcon, PlusIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { BankDetail } from "@/components/exams/staff/bank-detail";
import { useBankList } from "@/components/exams/staff/use-banks";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { fetchCountries, queryKeys } from "@/lib/console/queries";
import { PLATFORM_BANK_SCOPE } from "@/lib/exams/staff/keys";
import type { Bank } from "@/lib/exams/staff/types";
import { useCan } from "./console-context";
import { PlatformBankDialog } from "./platform-bank-dialog";
import { SECTION_ICONS } from "./section-icons";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "./states";

/**
 * `/platform/question-banks` (M42 follow-up 2): the platform-curated banks that schools with online exams may browse and copy. A
 * platform administrator lists, creates, renames and archives them, writes, imports and approves their questions (no second-person
 * rule on a platform bank) and may name the country and/or education system a bank is meant for. The question screens are the school
 * ones, pointed at `/api/v1/platform/question-banks`; the API decides every call (`platform.questionbank.manage`). Which bank is open
 * is component state, never the address; a question's solution is read with `gcTime: 0` and lives in its dialog only.
 */
export function PlatformQuestionBanksView() {
  const t = useTranslations("console.questionBanks");
  const allowed = useCan(P.questionBankManage);
  if (!allowed) return <NothingHere homeHref="/platform" />;
  return <Banks title={t("title")} description={t("subtitle")} />;
}

function Banks({ title, description }: { title: string; description: string }) {
  const t = useTranslations("console.questionBanks");
  const locale = useLocale();
  const { query, banks } = useBankList(PLATFORM_BANK_SCOPE);
  const [selected, setSelected] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000 });
  // The words of every enabled country, for the audience of a bank and the languages a question may be written in.
  const names = useMemo(() => new Map((countries.data ?? []).map((c) => [c.code, c.nameI18n[locale] ?? c.nameI18n.en ?? c.code])), [countries.data, locale]);
  const languageCodes = useMemo(() => [...new Set((countries.data ?? []).flatMap((c) => c.languages.map((l) => l.code)))], [countries.data]);

  const newButton = query.isSuccess ? (
    <Button type="button" onClick={() => setCreating(true)} data-testid="platform-bank-new">
      <PlusIcon aria-hidden />
      {t("new")}
    </Button>
  ) : null;

  return (
    <div className={pageContainerClass("wide")} data-testid="platform-question-banks">
      <PageHeader icon={SECTION_ICONS.questionBanks} title={title} description={description} actions={selected ? null : newButton} />
      {selected ? (
        <BankDetail key={selected} schoolId={PLATFORM_BANK_SCOPE} bankId={selected} languageCodes={languageCodes} onBack={() => setSelected(null)} onOpenBank={setSelected} />
      ) : query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError && banks.length === 0 ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : banks.length === 0 ? (
        <EmptyNotice icon={LibraryIcon} action={newButton}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        <>
          <ul className="grid gap-3 md:grid-cols-2">
            {banks.map((bank) => (
              <BankCard key={bank.id} bank={bank} countryName={bank.countryCode ? (names.get(bank.countryCode) ?? bank.countryCode) : null} onOpen={() => setSelected(bank.id)} />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </>
      )}
      {creating ? (
        <PlatformBankDialog
          onClose={() => setCreating(false)}
          onSaved={(bank) => {
            setCreating(false);
            setSelected(bank.id);
          }}
        />
      ) : null}
    </div>
  );
}

function BankCard({ bank, countryName, onOpen }: { bank: Bank; countryName: string | null; onOpen: () => void }) {
  const t = useTranslations("console.questionBanks");
  const s = useTranslations("school.questionBanks");
  return (
    <li className="flex flex-col gap-3 rounded-lg border bg-card p-4" data-testid="platform-bank-row">
      <button type="button" onClick={onOpen} className="flex min-h-11 flex-col gap-2 rounded-md text-start focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none">
        <span className="flex flex-wrap items-center gap-2">
          {bank.status === "ARCHIVED" ? <Badge variant="info">{s("archived")}</Badge> : <Badge>{t("offered")}</Badge>}
          <Badge variant="outline" className="gap-1">
            <GlobeIcon className="size-3" aria-hidden />
            {countryName ?? t("anyCountry")}
          </Badge>
          {bank.educationSystemId ? <Badge variant="outline">{t("ofSystem")}</Badge> : null}
        </span>
        <span className="text-lg font-bold break-words">{bank.name}</span>
        <span className="text-sm">{s("counts", { total: bank.questionCount, approved: bank.approvedCount })}</span>
      </button>
    </li>
  );
}
