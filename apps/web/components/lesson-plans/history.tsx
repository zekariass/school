"use client";

import { HistoryIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { ObjectiveText } from "@/components/curriculum/topic-tree";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import { errorMessage } from "@/lib/console/errors";
import type { ObjectiveTag, Plan } from "@/lib/lesson-plans/types";
import { DecisionBadge } from "./badges";
import { PlanContentView } from "./plan-content";
import { usePlanObjectives, useRevision } from "./use-lesson-plans";

/** What was submitted and what reviewers decided, newest first. A submitted revision never changes and opens as it was. */
export function PlanHistory({ plan }: { plan: Plan }) {
  const t = useTranslations("school.lessonPlans.history");
  const formatInstant = useFormatInstant();
  const [open, setOpen] = useState<number | null>(null);
  const reviews = [...plan.reviews].sort((a, b) => b.revision - a.revision);
  const revisions = [...plan.revisions].sort((a, b) => b.revision - a.revision);

  return (
    <section aria-labelledby="lesson-plan-history-title" className="flex flex-col gap-3" data-testid="lesson-plan-history">
      <h2 id="lesson-plan-history-title" className="text-lg font-bold">
        {t("title")}
      </h2>
      {revisions.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t("none")}</p>
      ) : (
        <ul className="flex flex-col gap-2">
          {revisions.map((revision) => {
            const review = reviews.find((r) => r.revision === revision.revision);
            return (
              <li key={revision.revision} className="flex flex-col gap-2 rounded-2xl border bg-card p-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <p className="text-sm">
                    <span className="font-semibold">{t("revision", { number: revision.revision })}</span>{" "}
                    <span className="text-muted-foreground">{t("submittedAt", { time: formatInstant(revision.submittedAt) })}</span>
                  </p>
                  <Button type="button" variant="outline" size="sm" className="min-h-11" onClick={() => setOpen(revision.revision)} data-testid="lesson-plan-revision-open">
                    {t("open", { number: revision.revision })}
                  </Button>
                </div>
                {review ? (
                  <div className="flex flex-col gap-1 border-t pt-2 text-sm" data-testid="lesson-plan-review-entry">
                    <p className="flex flex-wrap items-center gap-2">
                      <DecisionBadge decision={review.decision} />
                      <span className="text-muted-foreground">
                        {review.reviewerName
                          ? t("decidedBy", { name: review.reviewerName, time: formatInstant(review.decidedAt) })
                          : t("decidedAt", { time: formatInstant(review.decidedAt) })}
                      </span>
                    </p>
                    {review.comment ? <p className="break-words whitespace-pre-wrap">{review.comment}</p> : null}
                  </div>
                ) : null}
              </li>
            );
          })}
        </ul>
      )}
      {open !== null ? <RevisionDialog plan={plan} revision={open} onClose={() => setOpen(null)} /> : null}
    </section>
  );
}

function RevisionDialog({ plan, revision, onClose }: { plan: Plan; revision: number; onClose: () => void }) {
  const t = useTranslations("school.lessonPlans.history");
  const tc = useTranslations("common");
  const stored = useRevision(plan.plan.id, revision);
  const tags = usePlanObjectives(plan.plan.id);

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-2xl">
        <div className="mb-1 flex items-start gap-3">
          <DialogIcon icon={HistoryIcon} />
          <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
            <DialogTitle>{t("dialogTitle", { number: revision })}</DialogTitle>
            <DialogDescription>{t("dialogHelp")}</DialogDescription>
          </DialogHeader>
        </div>
        {stored.data ? (
          <RevisionBody plan={plan} title={stored.data.title} content={stored.data.content} objectiveIds={stored.data.objectiveIds} resourceIds={stored.data.resourceIds} tags={tags.data ?? []} />
        ) : stored.isError ? (
          <ErrorNotice message={errorMessage(stored.error, t("failed"))} onRetry={() => void stored.refetch()} />
        ) : (
          <LoadingRows rows={3} />
        )}
        <DialogFooter>
          <Button type="button" variant="outline" onClick={onClose}>
            {tc("close")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/**
 * A revision keeps ids for its objectives and resources. They are named from what the plan holds now; the others are only
 * counted.
 */
export function RevisionBody({
  plan,
  title,
  content,
  objectiveIds,
  resourceIds,
  tags,
}: {
  plan: Plan;
  title: string;
  content: Record<string, unknown>;
  objectiveIds: readonly string[];
  resourceIds: readonly string[];
  tags: readonly ObjectiveTag[];
}) {
  const t = useTranslations("school.lessonPlans.history");
  const objectives = tags.filter((tag) => objectiveIds.includes(tag.objective.id));
  const resources = plan.resources.filter((r) => resourceIds.includes(r.resourceId));
  const otherObjectives = objectiveIds.length - objectives.length;
  const otherResources = resourceIds.length - resources.length;
  return (
    <div className="flex flex-col gap-4" data-testid="lesson-plan-revision">
      <p className="font-bold break-words">{title}</p>
      <PlanContentView fields={plan.template.fields} content={content} />
      {objectiveIds.length > 0 ? (
        <div className="flex flex-col gap-1.5">
          <p className="text-sm font-bold">{t("objectives")}</p>
          {objectives.map((tag) => (
            <ObjectiveText key={tag.objective.id} objective={tag.objective} />
          ))}
          {otherObjectives > 0 ? <p className="text-sm text-muted-foreground">{t("otherObjectives", { count: otherObjectives })}</p> : null}
        </div>
      ) : null}
      {resourceIds.length > 0 ? (
        <div className="flex flex-col gap-1.5">
          <p className="text-sm font-bold">{t("resources")}</p>
          {resources.map((resource) => (
            <p key={resource.resourceId} className="text-sm">
              {resource.title}
            </p>
          ))}
          {otherResources > 0 ? <p className="text-sm text-muted-foreground">{t("otherResources", { count: otherResources })}</p> : null}
        </div>
      ) : null}
    </div>
  );
}
