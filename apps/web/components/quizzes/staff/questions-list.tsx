"use client";

import { useTranslations } from "next-intl";
import { describeAnswer } from "@/lib/quizzes/describe";
import type { QuizQuestion } from "@/lib/quizzes/staff/types";
import { AnswerValue } from "../answer-value";

/** The questions of a quiz that can no longer change, each with its key (for the teacher only). */
export function QuestionsList({ questions }: { questions: readonly QuizQuestion[] }) {
  const t = useTranslations("school.quizzes.question");
  const labels = { none: t("noKey"), yes: t("true"), no: t("false") };
  return (
    <ol className="flex flex-col gap-3" data-testid="questions-list">
      {questions.map((question, index) => (
        <li key={question.id} className="flex flex-col gap-2 rounded-2xl border bg-card p-4">
          <p className="text-sm font-bold text-muted-foreground">
            {t("number", { number: index + 1 })} · {t(`types.${question.type}`)} · {t("pointsValue", { points: question.points })}
          </p>
          <p className="font-semibold break-words whitespace-pre-wrap">{question.prompt}</p>
          {question.type === "ESSAY" ? (
            <p className="text-sm text-muted-foreground">{t("essay")}</p>
          ) : (
            <div className="text-sm">
              <p className="font-semibold text-muted-foreground">{t("rightAnswer")}</p>
              <AnswerValue value={describeAnswer(question.type, question.options, question.targets, question.key)} labels={labels} />
              {question.key?.tolerance ? <p className="text-muted-foreground">{t("toleranceValue", { tolerance: question.key.tolerance })}</p> : null}
            </div>
          )}
          {question.explanation ? (
            <p className="text-sm break-words whitespace-pre-wrap">
              <span className="font-semibold">{t("explanation")}: </span>
              {question.explanation}
            </p>
          ) : null}
        </li>
      ))}
    </ol>
  );
}
