"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArchiveIcon, ArchiveRestoreIcon, ArrowLeftIcon, CheckCheckIcon, CopyIcon, FileUpIcon, PencilIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { DIFFICULTIES } from "@/lib/exams/staff/bank-form";
import { approveQuestions, updateBank } from "@/lib/exams/staff/bank-queries";
import { EXAM_STAFF_GC_MS, exk, isPlatformScope } from "@/lib/exams/staff/keys";
import type { Bank, BankQuestionStatus, BankQuestionSummary } from "@/lib/exams/staff/types";
import { fetchGrades, fetchSubjects, sk } from "@/lib/school/queries";
import { PlatformBankDialog } from "@/components/console/platform-bank-dialog";
import { BankDialog } from "./bank-dialog";
import { ImportDialog } from "./import-dialog";
import { QuestionDialog } from "./question-dialog";
import { useBank, useBankQuestions, useCopyBank } from "./use-banks";

const STATUSES: readonly BankQuestionStatus[] = ["DRAFT", "APPROVED", "RETIRED"];

interface Props {
  /** A school's id, or `PLATFORM_BANK_SCOPE` in the platform console. */
  schoolId: string;
  bankId: string;
  /** The languages a question may be written in: the school's, or the enabled countries' in the console. */
  languageCodes: readonly string[];
  onBack: () => void;
  onOpenBank: (bankId: string) => void;
}

export function BankDetail(props: Props) {
  const t = useTranslations("school.questionBanks");
  const query = useBank(props.schoolId, props.bankId);
  return (
    <div className="flex flex-col gap-4">
      <Button type="button" variant="ghost" className="self-start" onClick={props.onBack}>
        <ArrowLeftIcon aria-hidden />
        {t("back")}
      </Button>
      {query.data ? (
        <BankPanel {...props} bank={query.data} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : (
        <LoadingRows rows={4} />
      )}
    </div>
  );
}

type Open = { kind: "settings" } | { kind: "archive" } | { kind: "new" } | { kind: "import" } | { kind: "question"; id: string } | null;

/** One bank: its questions (without solutions until one is opened) and what the API says this person may do with it. */
export function BankPanel({ schoolId, bankId, bank, onOpenBank, languageCodes }: Props & { bank: Bank }) {
  const t = useTranslations("school.questionBanks");
  const c = useTranslations("console.questionBanks");
  const platformScope = isPlatformScope(schoolId);
  const queryClient = useQueryClient();
  const [status, setStatus] = useState<BankQuestionStatus | "">("");
  const [difficulty, setDifficulty] = useState("");
  const [open, setOpen] = useState<Open>(null);
  const [picked, setPicked] = useState<Record<string, number>>({});
  const [error, setError] = useState<string | null>(null);
  const { query, questions } = useBankQuestions(schoolId, bankId, status, difficulty);
  const copy = useCopyBank(schoolId, onOpenBank);
  const subjects = useQuery({ queryKey: sk.subjects(schoolId), queryFn: () => fetchSubjects(schoolId), staleTime: 5 * 60_000, gcTime: EXAM_STAFF_GC_MS, retry: false, enabled: !platformScope });
  const grades = useQuery({ queryKey: sk.grades(schoolId), queryFn: () => fetchGrades(schoolId), staleTime: 5 * 60_000, gcTime: EXAM_STAFF_GC_MS, retry: false, enabled: !platformScope });

  const refresh = () => queryClient.invalidateQueries({ queryKey: exk.banks(schoolId) });
  const archived = bank.status === "ARCHIVED";
  const mayAdd = bank.canContribute && !archived;
  const chosen = Object.entries(picked);

  const approve = useMutation({
    gcTime: 0,
    mutationFn: () => approveQuestions(schoolId, bankId, chosen.map(([questionId, expectedVersion]) => ({ questionId, expectedVersion }))),
    onSuccess: async () => {
      setPicked({});
      toast.success(t("approved"));
      await refresh();
    },
    onError: async (caught) => {
      setError(errorMessage(caught, t("failed")));
      // A question that changed meanwhile is read again, and nothing stays ticked at an old version.
      setPicked({});
      await refresh();
    },
  });
  const archive = useMutation({
    gcTime: 0,
    mutationFn: () => updateBank(schoolId, bankId, { status: archived ? "ACTIVE" : "ARCHIVED" }),
    onSuccess: async () => {
      setOpen(null);
      toast.success(t("saved"));
      await refresh();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <div className="flex flex-col gap-4" data-testid="bank-detail">
      <div className="flex flex-wrap items-center gap-2">
        <h2 className="text-xl font-bold break-words">{bank.name}</h2>
        {bank.platform ? <Badge>{t("platform")}</Badge> : <Badge variant="outline">{t(`visibility.${bank.visibility}`)}</Badge>}
        {archived ? <Badge variant="info">{t("archived")}</Badge> : null}
      </div>
      <p className="text-sm text-muted-foreground">
        {platformScope ? c("detailHelp", { total: bank.questionCount, approved: bank.approvedCount }) : bank.platform ? t("platformHelp") : t("counts", { total: bank.questionCount, approved: bank.approvedCount })}
      </p>

      <div className="flex flex-wrap gap-2">
        {mayAdd ? (
          <>
            <Button type="button" onClick={() => setOpen({ kind: "new" })} data-testid="question-new">
              <PlusIcon aria-hidden />
              {t("addQuestion")}
            </Button>
            <Button type="button" variant="outline" onClick={() => setOpen({ kind: "import" })} data-testid="question-import">
              <FileUpIcon aria-hidden />
              {t("importCsv")}
            </Button>
          </>
        ) : null}
        {bank.platform && !platformScope ? (
          <Button type="button" disabled={copy.pending} onClick={() => copy.run(bankId)} data-testid="bank-copy">
            <CopyIcon aria-hidden />
            {t("copy")}
          </Button>
        ) : null}
        {bank.canManage ? (
          <>
            <Button type="button" variant="outline" onClick={() => setOpen({ kind: "settings" })} data-testid="bank-settings">
              <PencilIcon aria-hidden />
              {t("settings")}
            </Button>
            <Button
              type="button"
              variant="outline"
              onClick={() => {
                setError(null);
                setOpen({ kind: "archive" });
              }}
              data-testid="bank-archive"
            >
              {archived ? <ArchiveRestoreIcon aria-hidden /> : <ArchiveIcon aria-hidden />}
              {t(archived ? "restore" : "archive")}
            </Button>
          </>
        ) : null}
      </div>
      {copy.error ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {copy.error}
        </p>
      ) : null}

      <div className="grid gap-3 sm:grid-cols-2">
        <SelectField
          label={t("filterStatus")}
          value={status}
          onChange={(value) => {
            setStatus(value as BankQuestionStatus | "");
            setPicked({});
          }}
          options={STATUSES.map((value) => ({ value, label: t(`status.${value}`) }))}
          noneLabel={t("allStatuses")}
        />
        <SelectField
          label={t("filterDifficulty")}
          value={difficulty}
          onChange={(value) => {
            setDifficulty(value);
            setPicked({});
          }}
          options={DIFFICULTIES.map((value) => ({ value: String(value), label: t("difficultyValue", { level: value }) }))}
          noneLabel={t("allDifficulties")}
        />
      </div>

      {error && open === null ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
      {chosen.length > 0 ? (
        <Button
          type="button"
          className="self-start"
          disabled={approve.isPending}
          onClick={() => {
            setError(null);
            approve.mutate();
          }}
          data-testid="questions-approve"
        >
          <CheckCheckIcon aria-hidden />
          {t("approveSelected", { count: chosen.length })}
        </Button>
      ) : null}

      {query.isPending ? (
        <LoadingRows rows={4} />
      ) : query.isError && questions.length === 0 ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : questions.length === 0 ? (
        <EmptyNotice>{t("noQuestions")}</EmptyNotice>
      ) : (
        <>
          <ul className="flex flex-col gap-2">
            {questions.map((question, index) => (
              <QuestionRow
                key={question.id}
                question={question}
                number={index + 1}
                selectable={question.canApprove}
                selected={picked[question.id] !== undefined}
                onSelect={(on) =>
                  setPicked((previous) => {
                    const next = { ...previous };
                    if (on) next[question.id] = question.questionVersion;
                    else delete next[question.id];
                    return next;
                  })
                }
                onOpen={() => setOpen({ kind: "question", id: question.id })}
              />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </>
      )}

      {open?.kind === "settings" ? (
        platformScope ? (
          <PlatformBankDialog bank={bank} onClose={() => setOpen(null)} onSaved={() => setOpen(null)} />
        ) : (
          <BankDialog schoolId={schoolId} bank={bank} subjects={subjects.data ?? []} grades={grades.data ?? []} onClose={() => setOpen(null)} onSaved={() => setOpen(null)} />
        )
      ) : null}
      {open?.kind === "archive" ? (
        <ConfirmDialog
          title={t(archived ? "restoreTitle" : "archiveTitle")}
          description={t(archived ? "restoreBody" : "archiveBody")}
          confirmLabel={t(archived ? "restore" : "archive")}
          destructive={!archived}
          pending={archive.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            archive.mutate();
          }}
          onClose={() => {
            setError(null);
            setOpen(null);
          }}
        />
      ) : null}
      {open?.kind === "new" ? <QuestionDialog schoolId={schoolId} bankId={bankId} languageCodes={languageCodes} onClose={() => setOpen(null)} /> : null}
      {open?.kind === "question" ? (
        <QuestionDialog key={open.id} schoolId={schoolId} bankId={bankId} questionId={open.id} languageCodes={languageCodes} onClose={() => setOpen(null)} />
      ) : null}
      {open?.kind === "import" ? <ImportDialog schoolId={schoolId} bankId={bankId} onClose={() => setOpen(null)} /> : null}
    </div>
  );
}

function QuestionRow({
  question,
  number,
  selectable,
  selected,
  onSelect,
  onOpen,
}: {
  question: BankQuestionSummary;
  number: number;
  selectable: boolean;
  selected: boolean;
  onSelect: (on: boolean) => void;
  onOpen: () => void;
}) {
  const t = useTranslations("school.questionBanks");
  const tq = useTranslations("school.quizzes.question");
  return (
    <li className="flex items-start gap-2 rounded-2xl border bg-card p-3" data-testid="bank-question-row">
      {selectable ? (
        <label className="grid size-11 shrink-0 cursor-pointer place-items-center">
          <input type="checkbox" className="size-5 accent-primary" aria-label={t("selectQuestion", { number })} checked={selected} onChange={(e) => onSelect(e.target.checked)} />
        </label>
      ) : null}
      <button type="button" onClick={onOpen} className="flex min-h-11 min-w-0 flex-1 flex-col gap-1 rounded-xl text-start focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none">
        <span className="line-clamp-2 font-semibold break-words">{question.prompt}</span>
        <span className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
          <Badge variant={question.status === "APPROVED" ? "default" : question.status === "RETIRED" ? "secondary" : "outline"}>{t(`status.${question.status}`)}</Badge>
          <span>{tq(`types.${question.type}`)}</span>
          <span>{tq("pointsValue", { points: question.points })}</span>
          {question.difficulty ? <span>{t("difficultyValue", { level: question.difficulty })}</span> : null}
        </span>
      </button>
    </li>
  );
}
