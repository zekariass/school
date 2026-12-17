"use client";

import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckIcon, FileSearchIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { MediaImage } from "@/components/media/media-image";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { errorMessage, hasProblemCode } from "@/lib/console/errors";
import { REVIEW_LIST_GC_MS, decideClassReview, fetchClassReviews, tk } from "@/lib/tutors/queries";
import { CLASS_REVIEW_REASONS, type ClassReviewItem, type ClassReviewReason } from "@/lib/tutors/types";
import { classDecisionBody, knownOr } from "@/lib/tutors/view";
import { ErrorNotice, EmptyNotice, LoadMore, LoadingRows } from "./states";
import { ReasonDialog } from "./tutor-dialogs";

/**
 * The group classes waiting for review (D67): a class is reviewed on its own, so the tutor's listing is not part of it. Every card
 * shows one class's title, description and pictures as plain text, and the decision names the revision that was read (409
 * `tutoring.group_class_changed` when the tutor changed the class since: the list is refreshed and the new words are read first).
 * Words stay in TanStack memory for a minute and nowhere else.
 */
export function ClassReviewList() {
  const t = useTranslations("console.tutors");
  const query = useInfiniteQuery({
    queryKey: tk.classReviews,
    queryFn: ({ pageParam }) => fetchClassReviews(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: REVIEW_LIST_GC_MS,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-4">
      <p className="text-sm text-muted-foreground">{t("classes.own")}</p>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("emptyClasses")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-3" data-testid="tutor-class-reviews">
        {items.map((item) => (
          <ClassReviewCard key={`${item.classId}-${item.contentRev}`} item={item} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

function ClassPicture({ mediaId, label }: { mediaId: string | undefined; label: string }) {
  const t = useTranslations("console.tutors.classes");
  return (
    <figure className="flex w-40 shrink-0 flex-col gap-1">
      <span className="grid aspect-video w-full place-items-center overflow-hidden rounded-xl bg-muted">
        {mediaId ? (
          <MediaImage
            mediaId={mediaId}
            variant="SMALL"
            alt={t("imageAlt")}
            width={160}
            height={90}
            className="size-full object-cover"
            fallback={<span className="px-2 text-center text-xs text-muted-foreground">{t("noImage")}</span>}
          />
        ) : (
          <span className="px-2 text-center text-xs text-muted-foreground">{t("noImage")}</span>
        )}
      </span>
      <figcaption className="text-xs text-muted-foreground">{label}</figcaption>
    </figure>
  );
}

/** One class waiting for review: its words and its picture(s) as plain text, and approve or return to draft. */
export function ClassReviewCard({ item }: { item: ClassReviewItem }) {
  const t = useTranslations("console.tutors");
  const formatInstant = useFormatInstant();
  const queryClient = useQueryClient();
  const problemText = useProblemText();
  const [dialog, setDialog] = useState<"reject" | "approve" | null>(null);

  const refresh = async () => {
    await queryClient.invalidateQueries({ queryKey: tk.classReviews });
  };
  const decide = useMutation({
    gcTime: 0,
    mutationFn: async (body: Parameters<typeof decideClassReview>[1]) => decideClassReview(item.classId ?? "", body),
    onSuccess: async () => {
      setDialog(null);
      await refresh();
    },
    onError: async (error) => {
      if (hasProblemCode(error, "tutoring.group_class_changed") || hasProblemCode(error, "tutoring.group_class_not_pending")) {
        setDialog(null);
        await refresh();
      }
    },
  });
  const changed = decide.isError && hasProblemCode(decide.error, "tutoring.group_class_changed");
  const run = (decision: "APPROVE" | "REJECT", reason: ClassReviewReason | "") => {
    const result = classDecisionBody(item.contentRev ?? 0, decision, reason);
    if (result.ok) decide.mutate(result.body);
  };
  const newImage = item.imageMediaId;
  const approvedImage = item.approvedImageMediaId;
  const imageChanged = !!approvedImage && approvedImage !== newImage;

  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="tutor-class-review" data-rev={item.contentRev}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="font-semibold">{item.tutorName}</p>
          <p className="text-sm text-muted-foreground">
            {item.countryCode} · {t(`classes.kind.${knownOr(item.deliveryMode, ["ONLINE", "HOME"], "ONLINE")}`)} · {t("classes.revision", { rev: item.contentRev ?? 0 })}
            {item.submittedAt ? ` · ${t("classes.submitted", { when: formatInstant(item.submittedAt) })}` : ""}
          </p>
        </div>
        <ToneBadge tone="neutral">{item.everApproved ? t("classes.isChange") : t("classes.isNew")}</ToneBadge>
      </div>
      <div className="flex flex-wrap items-start gap-4">
        <div className="flex flex-wrap gap-3">
          <ClassPicture mediaId={newImage} label={t("classes.newImage")} />
          {imageChanged ? <ClassPicture mediaId={approvedImage} label={t("classes.approvedImage")} /> : null}
        </div>
        <div className="min-w-0 flex-1">
          <p className="text-lg font-bold break-words" data-testid="tutor-class-review-title">
            {item.title}
          </p>
          <p className="text-sm break-words whitespace-pre-wrap">{item.description}</p>
          {item.subjectName ? (
            <p className="mt-2 text-sm text-muted-foreground">
              {t("classes.subject")}: {item.subjectName}
            </p>
          ) : null}
        </div>
      </div>
      {changed ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {t("classes.changed")}
        </p>
      ) : null}
      <div className="flex flex-wrap items-center gap-2">
        <Button type="button" size="sm" onClick={() => setDialog("approve")} data-testid="tutor-class-approve">
          <CheckIcon className="size-4" aria-hidden />
          {t("classes.approve")}
        </Button>
        <Button type="button" size="sm" variant="outline" onClick={() => setDialog("reject")} data-testid="tutor-class-reject">
          <XIcon className="size-4" aria-hidden />
          {t("classes.reject")}
        </Button>
      </div>
      {dialog === "approve" ? (
        <ConfirmDialog
          destructive={false}
          title={t("classes.approveTitle")}
          description={t("classes.approveBody")}
          confirmLabel={t("classes.approveConfirm")}
          pending={decide.isPending}
          error={decide.isError && !changed ? problemText(decide.error, t("loadFailed")) : null}
          onConfirm={() => run("APPROVE", "")}
          onClose={() => {
            decide.reset();
            setDialog(null);
          }}
        />
      ) : null}
      {dialog === "reject" ? (
        <ReasonDialog<ClassReviewReason>
          icon={XIcon}
          title={t("classes.rejectTitle")}
          description={t("classes.rejectBody")}
          confirmLabel={t("classes.rejectConfirm")}
          codes={CLASS_REVIEW_REASONS}
          reasonKey="classReason"
          pending={decide.isPending}
          error={decide.isError && !changed ? problemText(decide.error, t("loadFailed")) : null}
          onSubmit={(reason) => run("REJECT", reason)}
          onClose={() => {
            decide.reset();
            setDialog(null);
          }}
        />
      ) : null}
    </li>
  );
}
