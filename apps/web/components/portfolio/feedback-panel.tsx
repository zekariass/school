"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { MessageSquareTextIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { formatScore } from "@/lib/grading/entry";
import { fetchFeedback, pfk, retractFeedback, type PortfolioFeedback, type PortfolioItem } from "@/lib/portfolio/queries";
import { FeedbackDialog } from "./feedback-dialog";
import { usePortfolioPages } from "./use-portfolio";

/**
 * The teacher's formal feedback on one item. Who reads it is the API's decision (the student, the item's reviewers and
 * the student's own family, never classmates): the page mounts this only when the item says there is something to read
 * or to write (`showsFeedback`), and each entry offers edit and retract only with `canEdit` / `canRetract`. The texts
 * and scores are the snapshot the API sent, shown as plain text and kept in memory only.
 */
export function FeedbackPanel({ item }: { item: PortfolioItem }) {
  const t = useTranslations("school.portfolio.feedback");
  const queryClient = useQueryClient();
  const schoolId = item.schoolId;
  const { query, items } = usePortfolioPages<PortfolioFeedback>(pfk.feedback(schoolId, item.id), (cursor) => fetchFeedback(schoolId, item.id, cursor));
  /** The dialog: `{}` for new feedback, `{ existing }` to change one. */
  const [writing, setWriting] = useState<{ existing?: PortfolioFeedback } | null>(null);
  const [retracting, setRetracting] = useState<PortfolioFeedback | null>(null);

  const retract = useMutation({
    gcTime: 0,
    mutationFn: (feedback: PortfolioFeedback) => retractFeedback(schoolId, item.id, feedback.id),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: pfk.all });
      toast.success(t("retracted"));
      setRetracting(null);
    },
  });

  return (
    <section aria-labelledby="portfolio-feedback-title" className="flex flex-col gap-3" data-testid="portfolio-feedback">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="portfolio-feedback-title" className="text-lg font-bold">
          {t("title")}
        </h2>
        {item.capabilities.canGiveFeedback ? (
          <Button type="button" variant="outline" onClick={() => setWriting({})} data-testid="portfolio-feedback-new">
            <PlusIcon aria-hidden />
            {t("give")}
          </Button>
        ) : null}
      </div>
      <p className="text-sm text-muted-foreground">{t("privacy")}</p>
      {query.isPending ? (
        <LoadingRows rows={2} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice icon={MessageSquareTextIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-3">
          {items.map((feedback) => (
            <FeedbackCard key={feedback.id} feedback={feedback} onEdit={() => setWriting({ existing: feedback })} onRetract={() => setRetracting(feedback)} />
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />

      {writing ? <FeedbackDialog schoolId={schoolId} itemId={item.id} existing={writing.existing} onClose={() => setWriting(null)} /> : null}
      {retracting ? (
        <ConfirmDialog
          title={t("retractTitle")}
          description={t("retractBody")}
          confirmLabel={t("retract")}
          pending={retract.isPending}
          error={retract.isError ? errorMessage(retract.error, t("retractFailed")) : null}
          onConfirm={() => retract.mutate(retracting)}
          onClose={() => {
            retract.reset();
            setRetracting(null);
          }}
        />
      ) : null}
    </section>
  );
}

export function FeedbackCard({ feedback, onEdit, onRetract }: { feedback: PortfolioFeedback; onEdit: () => void; onRetract: () => void }) {
  const t = useTranslations("school.portfolio.feedback");
  const format = useFormatInstant();
  return (
    <li className="flex flex-col gap-2 rounded-xl border p-3 text-sm" data-testid="portfolio-feedback-entry">
      <p className="flex flex-wrap items-baseline justify-between gap-2">
        <span className="font-bold">{feedback.mine ? t("you") : (feedback.authorName ?? t("teacher"))}</span>
        <time dateTime={feedback.createdAt} className="text-xs text-muted-foreground">
          {format(feedback.createdAt)}
        </time>
      </p>
      {feedback.editedAt ? <p className="text-xs text-muted-foreground">{t("edited", { when: format(feedback.editedAt) })}</p> : null}
      {feedback.body ? <p className="break-words whitespace-pre-wrap">{feedback.body}</p> : null}
      {feedback.scores.length > 0 ? (
        <div className="flex flex-col gap-2 rounded-xl bg-muted/40 p-3" data-testid="portfolio-feedback-rubric">
          {feedback.rubricTitle ? <p className="font-semibold break-words">{feedback.rubricTitle}</p> : null}
          <dl className="flex flex-col gap-2">
            {feedback.scores.map((line) => (
              <div key={line.criterionId} className="flex flex-col">
                <dt className="font-medium break-words">{line.criterionTitle}</dt>
                <dd className="flex flex-wrap items-baseline gap-x-2">
                  <span>{line.levelLabel}</span>
                  <span className="text-muted-foreground tabular-nums">{t("points", { points: formatScore(line.points), max: formatScore(line.maxPoints) })}</span>
                </dd>
                {line.comment ? <dd className="break-words whitespace-pre-wrap text-muted-foreground">{line.comment}</dd> : null}
              </div>
            ))}
          </dl>
          {feedback.score !== undefined && feedback.maxScore !== undefined ? (
            <p className="font-semibold tabular-nums">{t("total", { score: formatScore(feedback.score), max: formatScore(feedback.maxScore) })}</p>
          ) : null}
        </div>
      ) : null}
      {feedback.canEdit || feedback.canRetract ? (
        <p className="flex gap-2">
          {feedback.canEdit ? (
            <Button type="button" variant="outline" size="sm" onClick={onEdit} data-testid="portfolio-feedback-edit">
              {t("edit")}
            </Button>
          ) : null}
          {feedback.canRetract ? (
            <Button type="button" variant="ghost" size="sm" onClick={onRetract} data-testid="portfolio-feedback-retract">
              {t("retract")}
            </Button>
          ) : null}
        </p>
      ) : null}
    </li>
  );
}
