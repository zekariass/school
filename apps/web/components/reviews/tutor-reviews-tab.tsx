"use client";

import { useInfiniteQuery, useQueryClient } from "@tanstack/react-query";
import { MessageSquareReplyIcon, StarIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { FormDialog } from "@/components/school/form-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Textarea } from "@/components/ui/textarea";
import { REVIEWS_GC_MS, fetchTutorReviews, replyToReview, rvk } from "@/lib/reviews/queries";
import { averageText, replyProblem } from "@/lib/reviews/rules";
import { REVIEW_TEXT_MAX } from "@/lib/reviews/types";
import { ReviewItem } from "./public-reviews";
import { StarRow } from "./stars";

/**
 * The tutor's own reviews (a tab of the tutor hub): the summary (how many, the average, and whether families see them yet: they do
 * only from the platform's minimum number of different families), then every published review as the public reads it (a role label,
 * the grade or age group, the subject, the stars and the words: never who wrote it), each with Reply until the tutor has given the one
 * public reply. The words live in memory only.
 */
export function TutorReviewsTab() {
  const t = useTranslations("reviews.tutor");
  const locale = useLocale();
  const problemText = useProblemText();
  const query = useInfiniteQuery({
    queryKey: rvk.tutor,
    queryFn: ({ pageParam }) => fetchTutorReviews(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: REVIEWS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const summary = query.data?.pages[0]?.summary;
  const items = query.data?.pages.flatMap((page) => page.items ?? []) ?? [];

  return (
    <Card data-testid="tutor-reviews">
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <StarIcon className="size-5 text-primary" aria-hidden />
          {t("title")}
        </CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {query.isPending ? <LoadingRows rows={3} /> : null}
        {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
        {summary && summary.reviewsEnabled === false ? (
          <p role="status" className="rounded-xl border p-3 text-sm" data-testid="reviews-off">
            {t("off")}
          </p>
        ) : null}
        {summary && summary.shownPublicly && summary.count && summary.count > 0 ? (
          <div className="flex flex-col gap-1" data-testid="tutor-summary">
            <p className="flex flex-wrap items-center gap-2">
              <StarRow value={summary.average} size="md" />
              <span className="font-semibold tabular-nums">{averageText(summary.average, locale)}</span>
              <span className="text-sm text-muted-foreground">{t("count", { count: summary.count })}</span>
            </p>
            <p className="text-sm text-muted-foreground" data-testid="shown-publicly">
              {t("shown")}
            </p>
          </div>
        ) : null}
        {summary && summary.reviewsEnabled && !summary.shownPublicly ? (
          <p role="status" className="rounded-xl border p-3 text-sm" data-testid="not-public-yet">
            {t("notShown", { min: summary.publicMinimum ?? 0 })}
          </p>
        ) : null}
        {query.isSuccess && summary?.shownPublicly && items.length === 0 ? <EmptyNotice icon={StarIcon}>{t("empty")}</EmptyNotice> : null}
        <ul className="flex flex-col gap-3">
          {items.map((review) => (
            <li key={review.id} className="flex flex-col gap-2">
              <ReviewItem review={{ ...review, body: review.text, edited: review.edited }} reportable />
              {review.canReply && review.id ? <ReplyButton reviewId={review.id} /> : null}
            </li>
          ))}
        </ul>
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </CardContent>
    </Card>
  );
}

function ReplyButton({ reviewId }: { reviewId: string }) {
  const t = useTranslations("reviews.tutor");
  const [open, setOpen] = useState(false);
  return (
    <>
      <div>
        <Button type="button" variant="outline" className="min-h-11" onClick={() => setOpen(true)} data-testid="reply-review">
          <MessageSquareReplyIcon aria-hidden />
          {t("reply")}
        </Button>
      </div>
      {open ? <ReplyDialog reviewId={reviewId} onClose={() => setOpen(false)} /> : null}
    </>
  );
}

/** The tutor's one reply: plain text of 1 to 1,000 characters, public next to the review; it cannot be changed afterwards (the dialog says so). */
function ReplyDialog({ reviewId, onClose }: { reviewId: string; onClose: () => void }) {
  const t = useTranslations("reviews.tutor");
  const problemText = useProblemText();
  const client = useQueryClient();
  const [text, setText] = useState("");
  const [shown, setShown] = useState(false);
  const problem = replyProblem(text);
  const send = useTutorMutation(
    (vars: { text: string }, key) => replyToReview(reviewId, vars.text.trim(), key),
    async () => {
      await client.invalidateQueries({ queryKey: rvk.root });
      onClose();
    },
  );
  return (
    <FormDialog
      icon={MessageSquareReplyIcon}
      title={t("replyTitle")}
      description={t("replyBody")}
      submitLabel={t("replySubmit")}
      pending={send.isPending}
      error={send.isError ? problemText(send.error, t("replyFailed")) : null}
      onClose={() => {
        send.reset();
        onClose();
      }}
      onSubmit={() => {
        setShown(true);
        if (!problem) send.mutate({ text });
      }}
    >
      <FormField label={t("replyText")} hint={t("replyHint", { max: REVIEW_TEXT_MAX })} error={shown && problem ? (problem === "empty" ? t("replyEmpty") : t("replyTooLong", { max: REVIEW_TEXT_MAX })) : null}>
        {(props) => <Textarea {...props} value={text} maxLength={REVIEW_TEXT_MAX * 2} onChange={(event) => setText(event.target.value)} data-testid="reply-text" />}
      </FormField>
    </FormDialog>
  );
}
