"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckCheckIcon, CircleHelpIcon, Loader2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { languageLabel } from "@school/i18n/locales";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { QuestionEditor } from "@/components/quizzes/staff/question-editor";
import { QuestionsList } from "@/components/quizzes/staff/questions-list";
import { SelectField } from "@/components/school/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import { errorMessage } from "@/lib/console/errors";
import { bankQuestionFrom, bankQuestionRequest, DIFFICULTIES, emptyBankQuestion, type BankQuestionState } from "@/lib/exams/staff/bank-form";
import { addBankQuestion, approveQuestions, changeBankQuestion, retireQuestion } from "@/lib/exams/staff/bank-queries";
import { exk } from "@/lib/exams/staff/keys";
import type { BankQuestionDetail, BankQuestionRequest } from "@/lib/exams/staff/types";
import { questionProblems } from "@/lib/quizzes/staff/question-form";
import type { QuizQuestion } from "@/lib/quizzes/staff/types";
import { useBankQuestion, useKeyTracker } from "./use-banks";

interface Props {
  schoolId: string;
  bankId: string;
  /** Absent for a new question. */
  questionId?: string;
  /** The languages a question may be written in (the school's, or the enabled countries' in the platform console). */
  languageCodes: readonly string[];
  onClose: () => void;
}

/** One bank question with its solution, for those the API gives it to: written, corrected, approved or retired here. */
export function QuestionDialog(props: Props) {
  if (!props.questionId) return <QuestionForm {...props} />;
  return <Existing {...props} questionId={props.questionId} />;
}

function Existing(props: Props & { questionId: string }) {
  const t = useTranslations("school.questionBanks");
  const query = useBankQuestion(props.schoolId, props.bankId, props.questionId);
  if (query.data) return <QuestionForm key={query.data.questionVersion + query.data.status} {...props} detail={query.data} />;
  return (
    <Shell onClose={props.onClose} title={t("questionTitle")}>
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : <LoadingRows rows={4} />}
    </Shell>
  );
}

function Shell({ title, description, onClose, footer, children }: { title: string; description?: string; onClose: () => void; footer?: React.ReactNode; children: React.ReactNode }) {
  const t = useTranslations("common");
  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-2xl">
        <div className="mb-1 flex items-start gap-3">
          <DialogIcon icon={CircleHelpIcon} />
          <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
            <DialogTitle>{title}</DialogTitle>
            <DialogDescription className={description ? undefined : "sr-only"}>{description ?? title}</DialogDescription>
          </DialogHeader>
        </div>
        {children}
        <DialogFooter>
          <Button type="button" variant="outline" onClick={onClose}>
            {t("close")}
          </Button>
          {footer}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function QuestionForm({ schoolId, bankId, questionId, detail, languageCodes, onClose }: Props & { detail?: BankQuestionDetail }) {
  const t = useTranslations("school.questionBanks");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const [initial] = useState<BankQuestionState>(() => (detail ? bankQuestionFrom(detail) : emptyBankQuestion()));
  const [state, setState] = useState<BankQuestionState>(initial);
  // The request of what was typed is built once: the choices of an ordering or a matching get random ids, and a retry of the
  // same question must send the same body under the same `Idempotency-Key`.
  const built = useRef<{ of: BankQuestionState; body: BankQuestionRequest } | null>(null);
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const dirty = state !== initial && JSON.stringify(state) !== JSON.stringify(initial);
  const editable = detail ? detail.canEdit : true;
  const languages = [...new Set([...languageCodes, ...(state.language ? [state.language] : [])])];

  const refresh = async () => {
    await queryClient.invalidateQueries({ queryKey: exk.banks(schoolId) });
  };
  const fail = (caught: unknown) => setError(errorMessage(caught, t("failed")));
  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (built.current?.of !== state) built.current = { of: state, body: bankQuestionRequest(state) };
      const { body } = built.current;
      if (detail && questionId) return changeBankQuestion(schoolId, bankId, questionId, body, detail.questionVersion);
      return addBankQuestion(schoolId, bankId, body, keys.keyFor(body));
    },
    onSuccess: async () => {
      keys.done();
      toast.success(t("questionSaved"));
      await refresh();
      onClose();
    },
    onError: fail,
  });
  const approve = useMutation({
    gcTime: 0,
    mutationFn: () => approveQuestions(schoolId, bankId, [{ questionId: detail!.id, expectedVersion: detail!.questionVersion }]),
    onSuccess: async () => {
      toast.success(t("approved"));
      await refresh();
      onClose();
    },
    onError: fail,
  });
  const retire = useMutation({
    gcTime: 0,
    mutationFn: () => retireQuestion(schoolId, bankId, detail!.id),
    onSuccess: async () => {
      toast.success(t("saved"));
      await refresh();
      onClose();
    },
    onError: fail,
  });
  const [retiring, setRetiring] = useState(false);
  const pending = save.isPending || approve.isPending || retire.isPending;

  return (
    <Shell
      title={t(detail ? "questionTitle" : "addQuestion")}
      description={detail && editable ? t("editHint") : undefined}
      onClose={onClose}
      footer={
        <>
          {detail?.canEdit ? (
            <Button type="button" variant="outline" disabled={pending} onClick={() => (retiring ? retire.mutate() : setRetiring(true))} data-testid="question-retire">
              {t(retiring ? "retireConfirm" : "retire")}
            </Button>
          ) : null}
          {detail?.canApprove && !dirty ? (
            <Button
              type="button"
              disabled={pending}
              onClick={() => {
                setError(null);
                approve.mutate();
              }}
              data-testid="question-approve"
            >
              <CheckCheckIcon aria-hidden />
              {t("approve")}
            </Button>
          ) : null}
          {editable && (dirty || !detail) ? (
            <Button
              type="button"
              disabled={pending}
              onClick={() => {
                setError(null);
                if (questionProblems(state.draft).length > 0) {
                  setShowProblems(true);
                  return;
                }
                save.mutate();
              }}
              data-testid="question-save"
            >
              {save.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
              {t("saveQuestion")}
            </Button>
          ) : null}
        </>
      }
    >
      {detail ? (
        <p>
          <Badge variant={detail.status === "APPROVED" ? "default" : "outline"}>{t(`status.${detail.status}`)}</Badge>
        </p>
      ) : null}
      {editable ? (
        <>
          <QuestionEditor
            standalone
            draft={state.draft}
            index={0}
            total={1}
            showProblems={showProblems}
            onChange={(draft) => setState((previous) => ({ ...previous, draft }))}
            onMove={() => undefined}
            onRemove={() => undefined}
          />
          <div className="grid gap-3 sm:grid-cols-2">
            <SelectField
              label={t("difficulty")}
              value={state.difficulty}
              onChange={(difficulty) => setState((previous) => ({ ...previous, difficulty }))}
              options={DIFFICULTIES.map((value) => ({ value: String(value), label: t("difficultyValue", { level: value }) }))}
              noneLabel={t("noDifficulty")}
            />
            <SelectField
              label={t("language")}
              value={state.language}
              onChange={(language) => setState((previous) => ({ ...previous, language }))}
              options={languages.map((code) => ({ value: code, label: languageLabel(code, locale) }))}
              noneLabel={t("noLanguage")}
            />
          </div>
        </>
      ) : detail ? (
        <QuestionsList questions={[detail as unknown as QuizQuestion]} />
      ) : null}
      {retiring ? <p className="text-sm font-medium">{t("retireBody")}</p> : null}
      {error ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
    </Shell>
  );
}
