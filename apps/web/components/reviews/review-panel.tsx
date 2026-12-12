"use client";

import { MessageSquareQuoteIcon, PencilIcon, StarIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useWhen } from "@/components/lessons/hooks";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { withdrawReview } from "@/lib/reviews/queries";
import { reviewControl } from "@/lib/reviews/rules";
import type { OwnReview, ReviewSource, ReviewState } from "@/lib/reviews/types";
import { RateDialog, useRefreshAfterReview } from "./rate-dialog";
import { StarRow } from "./stars";

/**
 * The review of a lesson or a class on the family's own page. Everything comes from the API's `review` state of the booking or the
 * enrolment: absent while reviews are off in the country (nothing is shown), `canReview` for "Rate", the family's own review with Edit
 * (once, while `canEdit`), Withdraw (while `canWithdraw`) and the tutor's reply. Whether a lesson is completed is the API's call: this
 * never looks at the lesson's status.
 */
export function ReviewPanel({ source, state }: { source: ReviewSource; state: ReviewState | undefined }) {
  const t = useTranslations("reviews.own");
  const when = useWhen();
  const control = reviewControl(state);
  const [rating, setRating] = useState(false);
  if (control === "none") return null;

  if (control === "write") {
    return (
      <section className="flex flex-col gap-3 rounded-3xl border bg-card p-5" aria-label={t("section")} data-testid="review-panel" data-control="write">
        <h2 className="flex items-center gap-2 text-lg font-semibold">
          <StarIcon className="size-5 text-primary" aria-hidden />
          {t("rateTitle")}
        </h2>
        <p className="text-sm text-muted-foreground">{t("rateBody")}</p>
        {state?.reviewUntil ? <p className="text-sm text-muted-foreground">{t("until", { date: `${when.day(state.reviewUntil)}, ${when.clock(state.reviewUntil)}` })}</p> : null}
        <div>
          <Button type="button" className="min-h-11" onClick={() => setRating(true)} data-testid="rate-button">
            <StarIcon aria-hidden />
            {source.kind === "booking" ? t("rateLesson") : t("rateClass")}
          </Button>
        </div>
        {rating ? <RateDialog source={source} onClose={() => setRating(false)} /> : null}
      </section>
    );
  }
  return <OwnReviewCard source={source} review={state?.review as OwnReview} />;
}

function OwnReviewCard({ source, review }: { source: ReviewSource; review: OwnReview }) {
  const t = useTranslations("reviews.own");
  const when = useWhen();
  const [editing, setEditing] = useState(false);
  const [withdrawing, setWithdrawing] = useState(false);
  const problemText = useProblemText();
  const refresh = useRefreshAfterReview();
  const withdraw = useTutorMutation(
    () => withdrawReview(review.id ?? ""),
    async () => {
      await refresh();
      setWithdrawing(false);
    },
  );
  const status = review.status;

  return (
    <section className="flex flex-col gap-3 rounded-3xl border bg-card p-5" aria-label={t("section")} data-testid="review-panel" data-control="own" data-status={status}>
      <h2 className="flex items-center gap-2 text-lg font-semibold">
        <MessageSquareQuoteIcon className="size-5 text-primary" aria-hidden />
        {t("yours")}
      </h2>
      {status === "WITHDRAWN" ? (
        <p className="text-sm text-muted-foreground" data-testid="review-withdrawn">
          {t("withdrawn")}
        </p>
      ) : (
        <>
          <p className="flex flex-wrap items-center gap-2">
            <StarRow value={review.rating} size="md" />
            <span className="font-semibold tabular-nums">{t("outOf", { rating: review.rating ?? 0 })}</span>
          </p>
          {review.text ? <p className="break-words whitespace-pre-wrap" data-testid="own-review-text">{review.text}</p> : null}
          {status === "HIDDEN_BY_MODERATION" ? (
            <p role="status" className="rounded-xl border border-warning/50 bg-warning/10 p-3 text-sm" data-testid="review-hidden">
              {t("hidden")}
            </p>
          ) : null}
          {review.editedAt ? <p className="text-sm text-muted-foreground">{t("edited")}</p> : null}
          {review.reply?.body ? (
            <blockquote className="flex flex-col gap-1 rounded-2xl bg-muted/50 p-3 text-sm" data-testid="own-review-reply">
              <span className="font-semibold">{t("reply")}</span>
              <span className="break-words whitespace-pre-wrap">{review.reply.body}</span>
            </blockquote>
          ) : null}
          {review.canEdit && review.editableUntil ? <p className="text-sm text-muted-foreground">{t("editUntil", { date: `${when.day(review.editableUntil)}, ${when.clock(review.editableUntil)}` })}</p> : null}
          <div className="flex flex-wrap items-center gap-2">
            {review.canEdit ? (
              <Button type="button" variant="outline" className="min-h-11" onClick={() => setEditing(true)} data-testid="edit-review">
                <PencilIcon aria-hidden />
                {t("edit")}
              </Button>
            ) : null}
            {review.canWithdraw ? (
              <Button type="button" variant="ghost" className="min-h-11" onClick={() => setWithdrawing(true)} data-testid="withdraw-review">
                <Trash2Icon aria-hidden />
                {t("withdraw")}
              </Button>
            ) : null}
          </div>
        </>
      )}
      {editing ? <RateDialog source={source} current={review} onClose={() => setEditing(false)} /> : null}
      {withdrawing ? (
        <ConfirmDialog
          title={t("withdrawTitle")}
          description={t("withdrawBody")}
          confirmLabel={t("withdrawConfirm")}
          pending={withdraw.isPending}
          error={withdraw.isError ? problemText(withdraw.error, t("withdrawFailed")) : null}
          onConfirm={() => withdraw.mutate(undefined)}
          onClose={() => {
            withdraw.reset();
            setWithdrawing(false);
          }}
        />
      ) : null}
    </section>
  );
}
