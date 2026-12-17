"use client";

import { ArrowDownIcon, ArrowUpIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { FormField } from "@/components/console/form-field";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { moveItem } from "@/lib/quizzes/move";
import {
  changeType,
  MAX_OPTIONS,
  MAX_OPTION_TEXT,
  MAX_PROMPT,
  newOption,
  questionProblems,
  removeOption,
  removeTarget,
  type QuestionDraft,
  type QuestionProblem,
} from "@/lib/quizzes/staff/question-form";
import { QUESTION_TYPES, type QuestionType, type QuizOption } from "@/lib/quizzes/types";

const iconButton = "size-11 shrink-0";

/** One question of a draft quiz with its key. Everything typed stays in the editor's state. */
export function QuestionEditor({
  draft,
  index,
  total,
  showProblems,
  onChange,
  onMove,
  onRemove,
  standalone = false,
}: {
  draft: QuestionDraft;
  index: number;
  total: number;
  showProblems: boolean;
  onChange: (draft: QuestionDraft) => void;
  onMove: (delta: -1 | 1) => void;
  onRemove: () => void;
  /** One question on its own (a question bank): no number, order or remove buttons, and no list item. */
  standalone?: boolean;
}) {
  const t = useTranslations("school.quizzes.question");
  const number = index + 1;
  const problems = showProblems ? questionProblems(draft) : [];
  const problem = (...which: QuestionProblem[]) => {
    const found = problems.find((p) => which.includes(p));
    return found ? t(`problems.${found}`) : null;
  };
  const set = (patch: Partial<QuestionDraft>) => onChange({ ...draft, ...patch });
  const keyProblem = problem("optionsTooFew", "optionRequired", "optionTooLong", "correctMissing", "truthMissing", "targetsTooFew", "matchMissing");

  const Wrapper = standalone ? "div" : "li";

  return (
    <Wrapper className={standalone ? "flex flex-col gap-3" : "flex flex-col gap-3 rounded-2xl border bg-card p-4"} data-testid="question-editor">
      <div className={standalone ? "hidden" : "flex flex-wrap items-center gap-2"}>
        <h4 className="me-auto font-bold">{t("number", { number })}</h4>
        <Button type="button" variant="outline" size="icon" className={iconButton} disabled={index === 0} aria-label={t("up", { number })} onClick={() => onMove(-1)}>
          <ArrowUpIcon aria-hidden />
        </Button>
        <Button type="button" variant="outline" size="icon" className={iconButton} disabled={index === total - 1} aria-label={t("down", { number })} onClick={() => onMove(1)}>
          <ArrowDownIcon aria-hidden />
        </Button>
        <Button type="button" variant="outline" size="icon" className={iconButton} aria-label={t("remove", { number })} onClick={onRemove}>
          <Trash2Icon aria-hidden />
        </Button>
      </div>

      <div className="grid gap-3 sm:grid-cols-[1fr_8rem]">
        <SelectField
          label={t("type")}
          value={draft.type}
          onChange={(type) => onChange(changeType(draft, type as QuestionType))}
          options={QUESTION_TYPES.map((value) => ({ value, label: t(`types.${value}`) }))}
        />
        <FormField label={t("points")} error={problem("pointsInvalid")}>
          {(props) => <Input {...props} inputMode="decimal" value={draft.points} onChange={(e) => set({ points: e.target.value })} />}
        </FormField>
      </div>
      <FormField label={t("prompt")} error={problem("promptRequired", "promptTooLong")}>
        {(props) => <Textarea {...props} rows={2} maxLength={MAX_PROMPT} value={draft.prompt} onChange={(e) => set({ prompt: e.target.value })} />}
      </FormField>

      <KeyFields draft={draft} onChange={onChange} />
      {keyProblem ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {keyProblem}
        </p>
      ) : null}
      {draft.type === "SHORT_TEXT" ? (
        <>
          <FormField label={t("accepted")} hint={t("acceptedHint")} error={problem("acceptedMissing", "acceptedTooMany", "acceptedTooLong")}>
            {(props) => <Textarea {...props} rows={3} value={draft.accepted} onChange={(e) => set({ accepted: e.target.value })} />}
          </FormField>
          <CheckboxField label={t("caseSensitive")} checked={draft.caseSensitive} onChange={(caseSensitive) => set({ caseSensitive })} />
        </>
      ) : null}
      {draft.type === "NUMERIC" ? (
        <div className="grid gap-3 sm:grid-cols-2">
          <FormField label={t("numberValue")} error={problem("numberInvalid")}>
            {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={draft.number} onChange={(e) => set({ number: e.target.value })} />}
          </FormField>
          <FormField label={t("tolerance")} error={problem("toleranceInvalid")}>
            {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={draft.tolerance} onChange={(e) => set({ tolerance: e.target.value })} />}
          </FormField>
        </div>
      ) : null}

      <FormField label={t("explanation")} hint={t("explanationHint")} error={problem("explanationTooLong")}>
        {(props) => <Textarea {...props} rows={2} maxLength={MAX_PROMPT} value={draft.explanation} onChange={(e) => set({ explanation: e.target.value })} />}
      </FormField>
    </Wrapper>
  );
}

/** The choices of a question and which of them are right (the list, the items, the pairs). */
function KeyFields({ draft, onChange }: { draft: QuestionDraft; onChange: (draft: QuestionDraft) => void }) {
  const t = useTranslations("school.quizzes.question");
  const set = (patch: Partial<QuestionDraft>) => onChange({ ...draft, ...patch });
  const rename = (list: QuizOption[], id: string, text: string) => list.map((o) => (o.id === id ? { ...o, text } : o));
  const option = (o: QuizOption, label: string, onText: (text: string) => void) => (
    <Input aria-label={label} value={o.text} maxLength={MAX_OPTION_TEXT} autoComplete="off" className="min-w-0 flex-1" onChange={(e) => onText(e.target.value)} />
  );
  const addOption = (label: string) =>
    draft.options.length < MAX_OPTIONS ? (
      <Button type="button" variant="outline" className="self-start" onClick={() => set({ options: [...draft.options, newOption()] })}>
        <PlusIcon aria-hidden />
        {label}
      </Button>
    ) : null;
  const removeButton = (label: string, onClick: () => void) => (
    <Button type="button" variant="ghost" size="icon" className={iconButton} aria-label={label} disabled={draft.options.length <= 2} onClick={onClick}>
      <Trash2Icon aria-hidden />
    </Button>
  );

  switch (draft.type) {
    case "SINGLE_CHOICE":
    case "MULTI_CHOICE": {
      const single = draft.type === "SINGLE_CHOICE";
      return (
        <fieldset className="flex flex-col gap-2">
          <legend className="mb-1 text-sm font-medium">{t(single ? "choicesOne" : "choicesMany")}</legend>
          {draft.options.map((o, i) => (
            <div key={o.id} className="flex items-center gap-2">
              <label className="grid size-11 shrink-0 cursor-pointer place-items-center">
                <input
                  type={single ? "radio" : "checkbox"}
                  name={draft.uid}
                  className="size-5 accent-primary"
                  aria-label={t("isCorrect", { number: i + 1 })}
                  checked={draft.correct.includes(o.id)}
                  onChange={(e) => set({ correct: single ? [o.id] : e.target.checked ? [...draft.correct, o.id] : draft.correct.filter((id) => id !== o.id) })}
                />
              </label>
              {option(o, t("choice", { number: i + 1 }), (text) => set({ options: rename(draft.options, o.id, text) }))}
              {removeButton(t("removeChoice", { number: i + 1 }), () => onChange(removeOption(draft, o.id)))}
            </div>
          ))}
          {addOption(t("addChoice"))}
        </fieldset>
      );
    }
    case "TRUE_FALSE":
      return (
        <fieldset className="flex flex-wrap gap-4">
          <legend className="mb-1 text-sm font-medium">{t("rightAnswer")}</legend>
          {[true, false].map((value) => (
            <label key={String(value)} className="flex min-h-11 cursor-pointer items-center gap-2 text-sm font-medium">
              <input type="radio" name={draft.uid} className="size-5 accent-primary" checked={draft.truth === value} onChange={() => set({ truth: value })} />
              {t(value ? "true" : "false")}
            </label>
          ))}
        </fieldset>
      );
    case "ORDERING":
      return (
        <fieldset className="flex flex-col gap-2">
          <legend className="mb-1 text-sm font-medium">{t("orderItems")}</legend>
          {draft.options.map((o, i) => (
            <div key={o.id} className="flex items-center gap-2">
              <span aria-hidden className="w-6 shrink-0 text-center font-bold text-muted-foreground">
                {i + 1}
              </span>
              {option(o, t("item", { number: i + 1 }), (text) => set({ options: rename(draft.options, o.id, text) }))}
              <Button type="button" variant="ghost" size="icon" className={iconButton} disabled={i === 0} aria-label={t("itemUp", { number: i + 1 })} onClick={() => set({ options: moveItem(draft.options, i, -1) })}>
                <ArrowUpIcon aria-hidden />
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                className={iconButton}
                disabled={i === draft.options.length - 1}
                aria-label={t("itemDown", { number: i + 1 })}
                onClick={() => set({ options: moveItem(draft.options, i, 1) })}
              >
                <ArrowDownIcon aria-hidden />
              </Button>
              {removeButton(t("removeItem", { number: i + 1 }), () => onChange(removeOption(draft, o.id)))}
            </div>
          ))}
          {addOption(t("addItem"))}
        </fieldset>
      );
    case "MATCHING":
      return (
        <div className="grid gap-4 lg:grid-cols-2">
          <fieldset className="flex flex-col gap-3">
            <legend className="mb-1 text-sm font-medium">{t("matchItems")}</legend>
            {draft.options.map((o, i) => (
              <div key={o.id} className="flex flex-col gap-2 rounded-xl border p-2">
                <div className="flex items-center gap-2">
                  {option(o, t("item", { number: i + 1 }), (text) => set({ options: rename(draft.options, o.id, text) }))}
                  {removeButton(t("removeItem", { number: i + 1 }), () => onChange(removeOption(draft, o.id)))}
                </div>
                <SelectField
                  label={t("matchesWith", { number: i + 1 })}
                  value={draft.matches[o.id] ?? ""}
                  onChange={(targetId) => set({ matches: { ...draft.matches, [o.id]: targetId } })}
                  options={draft.targets.map((target, j) => ({ value: target.id, label: target.text.trim() || t("target", { number: j + 1 }) }))}
                  placeholder={t("choose")}
                />
              </div>
            ))}
            {addOption(t("addItem"))}
          </fieldset>
          <fieldset className="flex flex-col gap-2">
            <legend className="mb-1 text-sm font-medium">{t("matchTargets")}</legend>
            {draft.targets.map((o, i) => (
              <div key={o.id} className="flex items-center gap-2">
                {option(o, t("target", { number: i + 1 }), (text) => set({ targets: rename(draft.targets, o.id, text) }))}
                <Button type="button" variant="ghost" size="icon" className={iconButton} disabled={draft.targets.length <= 2} aria-label={t("removeTarget", { number: i + 1 })} onClick={() => onChange(removeTarget(draft, o.id))}>
                  <Trash2Icon aria-hidden />
                </Button>
              </div>
            ))}
            {draft.targets.length < MAX_OPTIONS ? (
              <Button type="button" variant="outline" className="self-start" onClick={() => set({ targets: [...draft.targets, newOption()] })}>
                <PlusIcon aria-hidden />
                {t("addTarget")}
              </Button>
            ) : null}
          </fieldset>
        </div>
      );
    case "ESSAY":
      return <p className="text-sm text-muted-foreground">{t("essay")}</p>;
    case "SHORT_TEXT":
    case "NUMERIC":
      return null;
  }
}
