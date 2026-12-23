"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LibraryIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { languageLabel } from "@school/i18n/locales";
import { FormField } from "@/components/console/form-field";
import { LoadingRows, LoadMore } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { composeProblems, composeRequest, DIFFICULTIES, emptyCompose, type ComposeProblem, type ComposeState } from "@/lib/exams/staff/bank-form";
import { composeFromBanks } from "@/lib/exams/staff/bank-queries";
import { qzk } from "@/lib/quizzes/keys";
import { QUESTION_TYPES } from "@/lib/quizzes/types";
import { cn } from "@/lib/utils";
import { useBankList, useBankQuestions, useKeyTracker } from "./use-banks";
import { ChipCheck } from "@/components/ui/chip";

/**
 * Copies approved bank questions into a draft quiz: the ones ticked, or a number drawn at random. The quiz keeps its own
 * copy, so a later change in the bank never changes it. No solution is read here.
 */
export function ComposeDialog({
  schoolId,
  classId,
  quizId,
  onClose,
  onAdded,
}: {
  schoolId: string;
  classId: string;
  quizId: string;
  onClose: () => void;
  onAdded: () => void;
}) {
  const t = useTranslations("school.questionBanks.compose");
  const tb = useTranslations("school.questionBanks");
  const tq = useTranslations("school.quizzes.question");
  const locale = useLocale();
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const [state, setState] = useState<ComposeState>(emptyCompose);
  const [problems, setProblems] = useState<ComposeProblem[]>([]);
  const [error, setError] = useState<string | null>(null);
  const banks = useBankList(schoolId);
  const approved = useBankQuestions(schoolId, state.bankId, "APPROVED", state.difficulty, state.bankId !== "" && state.mode === "pick");
  const set = (patch: Partial<ComposeState>) => setState((previous) => ({ ...previous, ...patch }));
  const usable = banks.banks.filter((bank) => bank.status === "ACTIVE" && bank.approvedCount > 0);

  const add = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const body = composeRequest(state);
      return composeFromBanks(schoolId, classId, quizId, body, keys.keyFor({ bankId: state.bankId, body }));
    },
    onSuccess: async (result) => {
      keys.done();
      toast.success(t("added", { added: result.added, skipped: result.skipped }));
      await queryClient.invalidateQueries({ queryKey: qzk.classAll(schoolId, classId) });
      onAdded();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      icon={LibraryIcon}
      title={t("title")}
      description={t("help")}
      submitLabel={t("submit")}
      pending={add.isPending}
      error={error}
      onClose={onClose}
      className="sm:max-w-2xl"
      onSubmit={() => {
        setError(null);
        const found = composeProblems(state);
        setProblems(found);
        if (found.length === 0) add.mutate();
      }}
    >
      {banks.query.isPending ? (
        <LoadingRows rows={2} />
      ) : (
        <SelectField
          label={t("bank")}
          value={state.bankId}
          onChange={(bankId) => set({ bankId, picked: [] })}
          options={usable.map((bank) => ({ value: bank.id, label: `${bank.name} (${bank.approvedCount})` }))}
          placeholder={t("chooseBank")}
          error={banks.query.isError ? errorMessage(banks.query.error, tb("loadFailed")) : problems.includes("bankRequired") ? t("problems.bankRequired") : null}
          hint={banks.query.isSuccess && usable.length === 0 ? t("noBanks") : undefined}
        />
      )}
      <LoadMore hasMore={!!banks.query.hasNextPage} loading={banks.query.isFetchingNextPage} onClick={() => void banks.query.fetchNextPage()} />

      <div role="group" aria-label={t("how")} className="flex flex-wrap gap-2">
        {(["pick", "draw"] as const).map((mode) => (
          <button
            key={mode}
            type="button"
            aria-pressed={state.mode === mode}
            onClick={() => set({ mode })}
            className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", state.mode === mode ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
          >
            <ChipCheck selected={state.mode === mode} />
            {t(mode)}
          </button>
        ))}
      </div>

      <SelectField
        label={tb("difficulty")}
        value={state.difficulty}
        onChange={(difficulty) => set({ difficulty })}
        options={DIFFICULTIES.map((value) => ({ value: String(value), label: tb("difficultyValue", { level: value }) }))}
        noneLabel={tb("allDifficulties")}
      />

      {state.mode === "draw" ? (
        <>
          <FormField label={t("count")} error={problems.includes("countInvalid") ? t("problems.countInvalid") : null}>
            {(props) => <Input {...props} inputMode="numeric" className="max-w-32" value={state.count} onChange={(e) => set({ count: e.target.value })} />}
          </FormField>
          <div className="grid gap-3 sm:grid-cols-2">
            <SelectField label={tq("type")} value={state.type} onChange={(type) => set({ type })} options={QUESTION_TYPES.map((value) => ({ value, label: tq(`types.${value}`) }))} noneLabel={t("anyType")} />
            <SelectField
              label={tb("language")}
              value={state.language}
              onChange={(language) => set({ language })}
              options={school.country.languageCodes.map((code) => ({ value: code, label: languageLabel(code, locale) }))}
              noneLabel={t("anyLanguage")}
            />
          </div>
        </>
      ) : state.bankId ? (
        <fieldset className="flex flex-col gap-2">
          <legend className="mb-1 text-sm font-medium">{t("chosen", { count: state.picked.length })}</legend>
          {approved.query.isPending ? (
            <LoadingRows rows={3} />
          ) : approved.query.isError ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {errorMessage(approved.query.error, tb("loadFailed"))}
            </p>
          ) : approved.questions.length === 0 ? (
            <p className="text-sm text-muted-foreground">{tb("noQuestions")}</p>
          ) : (
            <ul className="flex max-h-72 flex-col gap-1 overflow-y-auto">
              {approved.questions.map((question) => (
                <li key={question.id}>
                  <label className="flex min-h-11 cursor-pointer items-start gap-3 rounded-md border px-3 py-2 has-checked:border-primary has-checked:bg-accent">
                    <input
                      type="checkbox"
                      className="mt-0.5 size-5 shrink-0 accent-primary"
                      checked={state.picked.includes(question.id)}
                      onChange={(e) => set({ picked: e.target.checked ? [...state.picked, question.id] : state.picked.filter((id) => id !== question.id) })}
                    />
                    <span className="min-w-0">
                      <span className="line-clamp-2 break-words">{question.prompt}</span>
                      <span className="text-sm text-muted-foreground">
                        {tq(`types.${question.type}`)} · {tq("pointsValue", { points: question.points })}
                      </span>
                    </span>
                  </label>
                </li>
              ))}
            </ul>
          )}
          <LoadMore hasMore={!!approved.query.hasNextPage} loading={approved.query.isFetchingNextPage} onClick={() => void approved.query.fetchNextPage()} />
          {problems.includes("nothingPicked") || problems.includes("tooManyPicked") ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {t(problems.includes("tooManyPicked") ? "problems.tooManyPicked" : "problems.nothingPicked")}
            </p>
          ) : null}
        </fieldset>
      ) : null}
    </FormDialog>
  );
}
