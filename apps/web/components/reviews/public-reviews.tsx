"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { FlagIcon, TrendingUpIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { REVIEWS_GC_MS, fetchPublicReviews, rvk } from "@/lib/reviews/queries";
import { averageText, gradeOf } from "@/lib/reviews/rules";
import type { DirectoryRating, PublicReview } from "@/lib/reviews/types";
import { StarRow } from "./stars";

/**
 * The average and the number of reviews, and "recently booked" where the API sent them. Both are absent until the platform's minimums
 * are met (and while reviews are off), and then nothing is drawn: there is no "0 reviews", no empty stars and no explanation. The
 * numbers are exactly what the API said.
 */
export function RatingSummary({
  rating,
  recentlyBooked,
  className,
  onOpenReviews,
}: {
  rating: DirectoryRating | undefined;
  recentlyBooked: number | undefined;
  className?: string;
  /** Given on the profile (where the reviews follow): the rating becomes a button that leads to them. Nothing goes into the address. */
  onOpenReviews?: () => void;
}) {
  const t = useTranslations("reviews.summary");
  const locale = useLocale();
  if (!rating && recentlyBooked === undefined) return null;
  return (
    <div className={className ?? "flex flex-wrap items-center gap-x-4 gap-y-1"} data-testid="rating-summary">
      {rating ? (
        <p className="flex items-center gap-2" data-testid="rating">
          {onOpenReviews ? (
            <button
              type="button"
              className="inline-flex min-h-11 items-center gap-2 rounded-lg focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
              onClick={onOpenReviews}
              data-testid="rating-open-reviews"
            >
              <StarRow value={rating.average} />
              <span className="font-semibold tabular-nums">{averageText(rating.average, locale)}</span>
              <span className="text-sm text-muted-foreground underline underline-offset-4">{t("count", { count: rating.count ?? 0 })}</span>
              <span className="sr-only">{t("readReviews")}</span>
            </button>
          ) : (
            <>
              <StarRow value={rating.average} />
              <span className="font-semibold tabular-nums">{averageText(rating.average, locale)}</span>
              <span className="text-sm text-muted-foreground">{t("count", { count: rating.count ?? 0 })}</span>
            </>
          )}
        </p>
      ) : null}
      {recentlyBooked !== undefined ? (
        <p className="flex items-center gap-1.5 text-sm text-muted-foreground" data-testid="recently-booked">
          <TrendingUpIcon className="size-4 text-brand" aria-hidden />
          {t("recentlyBooked", { count: recentlyBooked })}
        </p>
      ) : null}
    </div>
  );
}

/** The id of the reviews section of a profile: the rating in the header leads here (scroll and focus, no hash in the address). */
export const PROFILE_REVIEWS_ID = "profile-reviews";

/**
 * The reviews of a tutor on the public profile, newest first, a page at a time. The section exists only while the profile carries a
 * `rating` (the API sends none below its minimum or while reviews are off), so nothing is asked and nothing is drawn otherwise. A review
 * shows the author's role label, the learner's curriculum level (or age group) and the subject, the stars, the words as plain text and the tutor's
 * one reply: never a name. Report opens the one report dialog with the review's id.
 */
export function ProfileReviews({ tutorId, rating }: { tutorId: string; rating: DirectoryRating | undefined }) {
  const t = useTranslations("reviews.profile");
  const problemText = useProblemText();
  const query = useInfiniteQuery({
    queryKey: rvk.profile(tutorId),
    queryFn: ({ pageParam }) => fetchPublicReviews(tutorId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    enabled: !!rating,
    gcTime: REVIEWS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  if (!rating) return null;
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <Card id={PROFILE_REVIEWS_ID} tabIndex={-1} className="scroll-mt-24 outline-none" data-testid="profile-reviews">
      <CardHeader>
        <h2 className="leading-tight font-semibold">{t("title")}</h2>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        <RatingSummary rating={rating} recentlyBooked={undefined} />
        {query.isPending ? <LoadingRows rows={2} /> : null}
        {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
        <ul className="flex flex-col gap-3">
          {items.map((review) => (
            <li key={review.id}>
              <ReviewItem review={review} reportable />
            </li>
          ))}
        </ul>
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </CardContent>
    </Card>
  );
}

/** One review as the public (and the tutor) reads it. */
export function ReviewItem({ review, reportable = false }: { review: Pick<PublicReview, "id" | "authorRole" | "ageBand" | "grade" | "subject" | "rating" | "body" | "createdAt" | "edited" | "reply">; reportable?: boolean }) {
  const t = useTranslations("reviews.item");
  const tAge = useTranslations("lessons.ageBand");
  const locale = useLocale();
  const formatDate = useFormatDate();
  const [reporting, setReporting] = useState(false);
  const grade = gradeOf(review, locale);
  const who = [review.authorRole === "LEARNER" ? t("learner") : t("parent"), grade || (review.ageBand ? tAge(review.ageBand as Parameters<typeof tAge>[0]) : ""), review.subject ?? ""].filter(Boolean);
  return (
    <article className="flex flex-col gap-2 rounded-2xl border p-4" data-testid="review-item" aria-label={t("label", { rating: review.rating ?? 0 })}>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <StarRow value={review.rating} />
        {review.createdAt ? <time dateTime={review.createdAt} className="text-sm text-muted-foreground">{formatDate(review.createdAt.slice(0, 10))}</time> : null}
      </div>
      <p className="text-sm font-medium break-words" data-testid="review-who">
        {who.join(" · ")}
      </p>
      {review.body ? <p className="break-words whitespace-pre-wrap" data-testid="review-body">{review.body}</p> : null}
      {review.edited ? <p className="text-xs text-muted-foreground">{t("edited")}</p> : null}
      {review.reply?.body ? (
        <blockquote className="flex flex-col gap-1 rounded-xl bg-muted/50 p-3 text-sm" data-testid="review-reply">
          <span className="font-semibold">{t("reply")}</span>
          <span className="break-words whitespace-pre-wrap">{review.reply.body}</span>
        </blockquote>
      ) : null}
      {reportable && review.id ? (
        <div>
          <Button type="button" variant="ghost" size="sm" className="w-fit" onClick={() => setReporting(true)} data-testid="report-review">
            <FlagIcon aria-hidden />
            {t("report")}
          </Button>
        </div>
      ) : null}
      {reporting && review.id ? <ReportDialog target={{ type: "TUTOR_REVIEW", id: review.id }} platform onClose={() => setReporting(false)} /> : null}
    </article>
  );
}
