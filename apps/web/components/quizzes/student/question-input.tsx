"use client";

import { ArrowDownIcon, ArrowUpIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId, useState } from "react";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { moveItem } from "@/lib/quizzes/move";
import { matchLeft, numericDraft, shownOrder, toggleOption, MAX_ESSAY, MAX_SHORT_TEXT, type AnswerDraft } from "@/lib/quizzes/student/answers";
import type { PaperQuestion } from "@/lib/quizzes/student/types";

const choiceClass = "flex min-h-11 cursor-pointer items-center gap-3 rounded-xl border px-3 py-2 has-checked:border-primary has-checked:bg-accent";

/**
 * The control of one question, made of native inputs and buttons so the whole quiz works from the keyboard. The browser is
 * told not to remember anything typed (`autoComplete="off"`).
 */
export function QuestionInput({
  question,
  draft,
  disabled,
  onChange,
}: {
  question: PaperQuestion;
  draft: AnswerDraft;
  disabled: boolean;
  onChange: (draft: AnswerDraft) => void;
}) {
  const t = useTranslations("family.quizzes.answer");
  const name = useId();
  const { answer } = draft;
  const [invalid, setInvalid] = useState(false);
  const clearable = (question.type === "SINGLE_CHOICE" && !!answer.optionId) || (question.type === "TRUE_FALSE" && answer.value !== undefined);
  const clear = clearable ? (
    <Button type="button" variant="ghost" size="sm" className="self-start" disabled={disabled} onClick={() => onChange({ answer: {} })}>
      {t("clear")}
    </Button>
  ) : null;

  switch (question.type) {
    case "SINGLE_CHOICE":
      return (
        <div className="flex flex-col gap-2">
          {question.options.map((option) => (
            <label key={option.id} className={choiceClass}>
              <input type="radio" className="size-5 accent-primary" name={name} checked={answer.optionId === option.id} disabled={disabled} onChange={() => onChange({ answer: { optionId: option.id } })} />
              <span className="break-words">{option.text}</span>
            </label>
          ))}
          {clear}
        </div>
      );
    case "MULTI_CHOICE":
      return (
        <div className="flex flex-col gap-2">
          <p className="text-sm text-muted-foreground">{t("several")}</p>
          {question.options.map((option) => (
            <label key={option.id} className={choiceClass}>
              <input
                type="checkbox"
                className="size-5 accent-primary"
                checked={answer.optionIds?.includes(option.id) === true}
                disabled={disabled}
                onChange={(e) => onChange({ answer: toggleOption(answer, option.id, e.target.checked) })}
              />
              <span className="break-words">{option.text}</span>
            </label>
          ))}
        </div>
      );
    case "TRUE_FALSE":
      return (
        <div className="flex flex-col gap-2">
          {[true, false].map((value) => (
            <label key={String(value)} className={choiceClass}>
              <input type="radio" className="size-5 accent-primary" name={name} checked={answer.value === value} disabled={disabled} onChange={() => onChange({ answer: { value } })} />
              <span>{t(value ? "true" : "false")}</span>
            </label>
          ))}
          {clear}
        </div>
      );
    case "SHORT_TEXT":
      return (
        <FormField label={t("yours")}>
          {(props) => (
            <Input {...props} autoComplete="off" value={answer.text ?? ""} maxLength={MAX_SHORT_TEXT} disabled={disabled} onChange={(e) => onChange({ answer: e.target.value ? { text: e.target.value } : {} })} />
          )}
        </FormField>
      );
    case "ESSAY":
      return (
        <FormField label={t("yours")}>
          {(props) => (
            <Textarea {...props} autoComplete="off" rows={8} value={answer.text ?? ""} maxLength={MAX_ESSAY} disabled={disabled} onChange={(e) => onChange({ answer: e.target.value ? { text: e.target.value } : {} })} />
          )}
        </FormField>
      );
    case "NUMERIC":
      return (
        <FormField label={t("yours")} error={invalid ? t("numberInvalid") : null}>
          {(props) => (
            <Input
              {...props}
              autoComplete="off"
              inputMode="decimal"
              className="max-w-xs"
              value={draft.numberText ?? ""}
              disabled={disabled}
              onChange={(e) => {
                const next = numericDraft(e.target.value);
                setInvalid(next.invalid);
                onChange(next.draft);
              }}
            />
          )}
        </FormField>
      );
    case "MATCHING":
      return (
        <div className="flex flex-col gap-3">
          {question.options.map((left) => (
            <SelectField
              key={left.id}
              label={left.text}
              value={answer.pairs?.find((p) => p.leftId === left.id)?.rightId ?? ""}
              onChange={(rightId) => onChange({ answer: matchLeft(answer, left.id, rightId) })}
              options={question.targets.map((target) => ({ value: target.id, label: target.text }))}
              noneLabel={t("notMatched")}
              disabled={disabled}
            />
          ))}
        </div>
      );
    case "ORDERING":
      return <OrderingInput question={question} draft={draft} disabled={disabled} onChange={onChange} />;
  }
}

/** Items put in order with "up" and "down" buttons; nothing is saved until the student moves one or keeps the order shown. */
function OrderingInput({
  question,
  draft,
  disabled,
  onChange,
}: {
  question: PaperQuestion;
  draft: AnswerDraft;
  disabled: boolean;
  onChange: (draft: AnswerDraft) => void;
}) {
  const t = useTranslations("family.quizzes.answer");
  const [moved, setMoved] = useState("");
  const order = shownOrder(
    draft.answer,
    question.options.map((o) => o.id),
  );
  const text = (id: string) => question.options.find((o) => o.id === id)?.text ?? "";
  const chosen = (draft.answer.order?.length ?? 0) > 0;

  function move(index: number, delta: -1 | 1) {
    const next = moveItem(order, index, delta);
    setMoved(t("moved", { item: text(order[index]!), position: index + delta + 1 }));
    onChange({ answer: { order: next } });
  }

  return (
    <div className="flex flex-col gap-2">
      <p className="text-sm text-muted-foreground">{t("orderHelp")}</p>
      <ol className="flex flex-col gap-2">
        {order.map((id, index) => (
          <li key={id} className="flex items-center gap-2 rounded-xl border px-3 py-1.5">
            <span aria-hidden className="w-6 shrink-0 font-bold text-muted-foreground">
              {index + 1}
            </span>
            <span className="min-w-0 flex-1 break-words">{text(id)}</span>
            <Button type="button" variant="outline" size="icon" className="size-11" disabled={disabled || index === 0} aria-label={t("up", { item: text(id) })} onClick={() => move(index, -1)}>
              <ArrowUpIcon aria-hidden />
            </Button>
            <Button
              type="button"
              variant="outline"
              size="icon"
              className="size-11"
              disabled={disabled || index === order.length - 1}
              aria-label={t("down", { item: text(id) })}
              onClick={() => move(index, 1)}
            >
              <ArrowDownIcon aria-hidden />
            </Button>
          </li>
        ))}
      </ol>
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-sm text-muted-foreground">{chosen ? t("ordered") : t("notOrdered")}</span>
        {chosen ? (
          <Button type="button" variant="ghost" size="sm" disabled={disabled} onClick={() => onChange({ answer: {} })}>
            {t("clear")}
          </Button>
        ) : (
          <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={() => onChange({ answer: { order } })}>
            {t("keepOrder")}
          </Button>
        )}
      </div>
      <p role="status" className="sr-only">
        {moved}
      </p>
    </div>
  );
}
