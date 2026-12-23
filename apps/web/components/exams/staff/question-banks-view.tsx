"use client";

import { CopyIcon, LibraryIcon, PlusIcon } from "lucide-react";
import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { EXAM_STAFF_GC_MS } from "@/lib/exams/staff/keys";
import type { Bank } from "@/lib/exams/staff/types";
import { fetchGrades, fetchSubjects, sk } from "@/lib/school/queries";
import { BankDetail } from "./bank-detail";
import { BankDialog } from "./bank-dialog";
import { useBankList, useCopyBank } from "./use-banks";

/**
 * The school's question banks and the platform's read-only ones, as the API lists them for this person. Which bank is open is
 * kept in component state, not in the address.
 */
export function QuestionBanksView() {
  const t = useTranslations("school.questionBanks");
  const { school } = useSchool();
  const { query, banks } = useBankList(school.id);
  const [selected, setSelected] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const subjects = useQuery({ queryKey: sk.subjects(school.id), queryFn: () => fetchSubjects(school.id), staleTime: 5 * 60_000, gcTime: EXAM_STAFF_GC_MS, retry: false });
  const grades = useQuery({ queryKey: sk.grades(school.id), queryFn: () => fetchGrades(school.id), staleTime: 5 * 60_000, gcTime: EXAM_STAFF_GC_MS, retry: false });

  const newButton = query.isSuccess ? (
    <Button type="button" onClick={() => setCreating(true)} data-testid="bank-new">
      <PlusIcon aria-hidden />
      {t("new")}
    </Button>
  ) : null;

  return (
    <div className={pageContainerClass("wide")} data-testid="question-banks">
      <PageHeader icon={LibraryIcon} title={t("title")} description={t("help")} actions={selected ? null : newButton} />
      {selected ? (
        <BankDetail key={selected} schoolId={school.id} bankId={selected} languageCodes={school.country.languageCodes} onBack={() => setSelected(null)} onOpenBank={setSelected} />
      ) : query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError && banks.length === 0 ? (
        // The API's own sentence: the feature may be off, or this person may not use banks.
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : banks.length === 0 ? (
        <EmptyNotice icon={LibraryIcon} action={newButton}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        <>
          <ul className="grid gap-3 md:grid-cols-2">
            {banks.map((bank) => (
              <BankRow
                key={bank.id}
                schoolId={school.id}
                bank={bank}
                subjectName={subjects.data?.find((s) => s.id === bank.subjectId)?.name}
                onOpen={() => setSelected(bank.id)}
                onCopied={setSelected}
              />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </>
      )}
      {creating ? (
        <BankDialog
          schoolId={school.id}
          subjects={subjects.data ?? []}
          grades={grades.data ?? []}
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

function BankRow({
  schoolId,
  bank,
  subjectName,
  onOpen,
  onCopied,
}: {
  schoolId: string;
  bank: Bank;
  subjectName: string | undefined;
  onOpen: () => void;
  onCopied: (bankId: string) => void;
}) {
  const t = useTranslations("school.questionBanks");
  const copy = useCopyBank(schoolId, onCopied);
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4 shadow-sm" data-testid="bank-row">
      <button type="button" onClick={onOpen} className="flex min-h-11 flex-col gap-2 rounded-xl text-start focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none">
        <span className="flex flex-wrap items-center gap-2">
          {bank.platform ? <Badge>{t("platform")}</Badge> : <Badge variant="outline">{t(`visibility.${bank.visibility}`)}</Badge>}
          {bank.status === "ARCHIVED" ? <Badge variant="info">{t("archived")}</Badge> : null}
          {bank.owned ? <Badge variant="secondary">{t("mine")}</Badge> : null}
        </span>
        <span className="text-lg font-bold break-words">{bank.name}</span>
        {subjectName ? <span className="text-sm text-muted-foreground">{subjectName}</span> : null}
        <span className="text-sm">{t("counts", { total: bank.questionCount, approved: bank.approvedCount })}</span>
      </button>
      {bank.platform ? (
        <Button type="button" variant="outline" className="self-start" disabled={copy.pending} onClick={() => copy.run(bank.id)} data-testid="bank-copy">
          <CopyIcon aria-hidden />
          {t("copy")}
        </Button>
      ) : null}
      {copy.error ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {copy.error}
        </p>
      ) : null}
    </li>
  );
}
