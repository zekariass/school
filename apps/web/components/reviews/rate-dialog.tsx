"use client";

import { useQueryClient } from "@tanstack/react-query";
import { StarIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Textarea } from "@/components/ui/textarea";
import { createReview, editReview } from "@/lib/reviews/queries";
import { draftProblem, editBody } from "@/lib/reviews/rules";
import { REVIEW_TEXT_MAX, type OwnReview, type Rating, type ReviewSource } from "@/lib/reviews/types";
import { StarPicker } from "./stars";

/** After a review was written, changed or withdrawn: the lessons and the classes are read again (the API says what may be done now). */
export function useRefreshAfterReview() {
  const client = useQueryClient();
  return async () => {
    await Promise.all([client.invalidateQueries({ queryKey: ["lessons"] }), client.invalidateQueries({ queryKey: ["groups"] }), client.invalidateQueries({ queryKey: ["reviews"] })]);
  };
}

/**
 * "Rate this lesson" and "Edit your review": a rating from 1 to 5 (a radio group of stars) and optional words, plain text of at most 1,000
 * characters. What is typed lives in this dialog's state and goes to the one request; the `Idempotency-Key` of a new review stays the same
 * only while the same request is retried after a lost answer (`useTutorMutation`). The API's refusal (window closed, already reviewed, not
 * allowed) is shown inline in its own words.
 */
export function RateDialog({ source, current, onClose }: { source: ReviewSource; current?: OwnReview | undefined; onClose: () => void }) {
  const t = useTranslations("reviews.rate");
  const problemText = useProblemText();
  const refresh = useRefreshAfterReview();
  const editing = current !== undefined;
  const [rating, setRating] = useState<Rating | undefined>((current?.rating as Rating | undefined) ?? undefined);
  const [text, setText] = useState(current?.text ?? "");
  const [shown, setShown] = useState(false);
  const problem = draftProblem(rating, text);
  const send = useTutorMutation(
    (vars: { rating: Rating; text: string }, key) => {
      if (editing && current?.id) {
        const body = editBody(current, vars.rating, vars.text);
        return body ? editReview(current.id, body) : Promise.resolve(current);
      }
      return createReview(source, { rating: vars.rating, ...(vars.text.trim() ? { text: vars.text.trim() } : {}) }, key);
    },
    async () => {
      await refresh();
      onClose();
    },
  );

  return (
    <FormDialog
      icon={StarIcon}
      title={editing ? t("editTitle") : t("title")}
      description={editing ? t("editBody") : t("body")}
      submitLabel={editing ? t("saveEdit") : t("submit")}
      pending={send.isPending}
      error={send.isError ? problemText(send.error, t("failed")) : null}
      onClose={() => {
        send.reset();
        onClose();
      }}
      onSubmit={() => {
        setShown(true);
        if (!problem && rating) send.mutate({ rating, text });
      }}
    >
      <StarPicker value={rating} onChange={setRating} legend={t("rating")} error={shown && problem === "rating" ? t("ratingRequired") : null} />
      <FormField label={t("text")} hint={t("hint", { max: REVIEW_TEXT_MAX })} error={shown && problem === "tooLong" ? t("tooLong", { max: REVIEW_TEXT_MAX }) : null}>
        {(props) => <Textarea {...props} value={text} maxLength={REVIEW_TEXT_MAX * 2} onChange={(event) => setText(event.target.value)} data-testid="review-text" />}
      </FormField>
    </FormDialog>
  );
}
