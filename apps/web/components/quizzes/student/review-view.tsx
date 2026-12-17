"use client";

import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { describeAnswer } from "@/lib/quizzes/describe";
import { STUDENT_QUIZZES } from "@/lib/quizzes/paths";
import type { Review, ReviewQuestion } from "@/lib/quizzes/student/types";
import { AnswerValue } from "../answer-value";
import { useReview } from "./use-student-quizzes";

/**
 * What the API releases of the student's counted attempt, shown as it is: the answers, the verdicts, the points and the score
 * are the API's; nothing is compared, added up or guessed here. A refusal is shown with the API's own sentence.
 */
export function ReviewScreen({ schoolId, quizId }: { schoolId: string; quizId: string }) {
  const t = useTranslations("family.quizzes.review");
  const query = useReview(schoolId, quizId);
  return (
    <div className="flex flex-col gap-4">
      <Link href={STUDENT_QUIZZES} className="inline-flex min-h-11 items-center self-start text-sm font-semibold text-primary hover:underline">
        {t("back")}
      </Link>
      {query.data ? (
        <ReviewContent review={query.data} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("unavailable"))} onRetry={() => void query.refetch()} />
      ) : (
        <LoadingRows rows={4} />
      )}
    </div>
  );
}

/** `viewer` only changes who the words speak of: the student's own answer, or the guardian's child's. */
export type ReviewViewer = "student" | "guardian";

export function ReviewContent({ review, viewer = "student" }: { review: Review; viewer?: ReviewViewer }) {
  const t = useTranslations("family.quizzes.review");
  const formatInstant = useFormatInstant();
  return (
    <div className="flex flex-col gap-4" data-testid="quiz-review">
      <header className="flex flex-col gap-1">
        <h1 className="text-2xl font-bold break-words">{review.title}</h1>
        <p className="text-sm text-muted-foreground">
          {t("attempt", { number: review.attemptNumber })}
          {review.submittedAt ? ` · ${formatInstant(review.submittedAt)}` : ""}
        </p>
        {review.score !== undefined && review.maxScore !== undefined ? <p className="text-lg font-bold">{t("score", { score: review.score, max: review.maxScore })}</p> : null}
      </header>
      <ol className="flex flex-col gap-4">
        {review.questions.map((question, index) => (
          <ReviewItem key={question.id} question={question} number={index + 1} viewer={viewer} />
        ))}
      </ol>
    </div>
  );
}

function ReviewItem({ question, number, viewer }: { question: ReviewQuestion; number: number; viewer: ReviewViewer }) {
  const t = useTranslations("family.quizzes.review");
  const labels = { none: t("noAnswer"), yes: t("true"), no: t("false") };
  const mine = describeAnswer(question.type, question.options, question.targets, question.yourAnswer);
  const released = question.correctAnswer;
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4">
      <div>
        <h2 className="text-sm font-bold text-muted-foreground">{t("question", { number })}</h2>
        <p className="font-semibold break-words whitespace-pre-wrap">{question.prompt}</p>
      </div>
      <dl className="flex flex-col gap-2 text-sm">
        <div>
          <dt className="font-semibold text-muted-foreground">{viewer === "guardian" ? t("childAnswer") : t("yourAnswer")}</dt>
          <dd>
            <AnswerValue value={mine} labels={labels} />
          </dd>
        </div>
        {released ? (
          <div data-testid="review-released">
            <dt className="font-semibold text-muted-foreground">{t("rightAnswer")}</dt>
            <dd>
              <AnswerValue value={describeAnswer(question.type, question.options, question.targets, released)} labels={labels} />
              {released.tolerance ? <span className="block text-muted-foreground">{t("tolerance", { tolerance: released.tolerance })}</span> : null}
            </dd>
          </div>
        ) : null}
        {question.explanation ? (
          <div>
            <dt className="font-semibold text-muted-foreground">{t("explanation")}</dt>
            <dd className="break-words whitespace-pre-wrap">{question.explanation}</dd>
          </div>
        ) : null}
        {question.feedback ? (
          <div>
            <dt className="font-semibold text-muted-foreground">{viewer === "guardian" ? t("childFeedback") : t("feedback")}</dt>
            <dd className="break-words whitespace-pre-wrap">{question.feedback}</dd>
          </div>
        ) : null}
      </dl>
      <p className="flex flex-wrap gap-x-4 text-sm font-semibold">
        {question.pointsAwarded !== undefined ? <span>{t("points", { awarded: question.pointsAwarded, max: question.points })}</span> : null}
        {question.correct === true || question.correct === false ? <span>{t(question.correct ? "checkRight" : "checkWrong")}</span> : null}
      </p>
    </li>
  );
}
