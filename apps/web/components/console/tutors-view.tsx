"use client";

import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckIcon, FileSearchIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { MediaImage } from "@/components/media/media-image";
import { ChipGroup } from "@/components/moderation/chips";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Link } from "@/i18n/navigation";
import { errorMessage, hasProblemCode } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { REVIEW_LIST_GC_MS, decideListing, fetchListingReviews, fetchQueue, tk } from "@/lib/tutors/queries";
import { QUEUE_STATUSES, REASON_CODES, VERIFICATION_STATUSES, type QueueStatus, type TutorListingReviewItem, type TutorQueueItem } from "@/lib/tutors/types";
import { knownOr, listingDecisionBody, verificationTone } from "@/lib/tutors/view";
import { useCan } from "./console-context";
import { ErrorNotice, EmptyNotice, LoadMore, LoadingRows } from "./states";
import { SECTION_ICONS } from "./section-icons";
import { ReasonDialog } from "./tutor-dialogs";
import { SuspendControls } from "./tutor-parts";

/**
 * `/platform/tutors`: the verification requests (one status at a time, oldest first) and the listings waiting for
 * review. A row holds a display name, a country, a status and counts, never a document; the request page is where one
 * is opened (one audited read). Lists are kept in memory for a minute after the screen is left.
 */
export function TutorsView() {
  const t = useTranslations("console.tutors");
  const canReview = useCan(P.tutorsReview);
  if (!canReview) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.tutors} title={t("title")} description={t("subtitle")} />
      <Tabs defaultValue="requests">
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-fit flex-wrap justify-start gap-1">
          <TabsTrigger value="requests" className="min-h-11 px-4">
            {t("tabs.requests")}
          </TabsTrigger>
          <TabsTrigger value="listings" className="min-h-11 px-4">
            {t("tabs.listings")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="requests">
          <RequestsList />
        </TabsContent>
        <TabsContent value="listings">
          <ListingsList />
        </TabsContent>
      </Tabs>
    </div>
  );
}

function RequestsList() {
  const t = useTranslations("console.tutors");
  const [status, setStatus] = useState<QueueStatus>("PENDING_REVIEW");
  const query = useInfiniteQuery({
    queryKey: tk.queue(status),
    queryFn: ({ pageParam }) => fetchQueue(status, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: REVIEW_LIST_GC_MS,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-4">
      <div className="rounded-2xl border bg-card p-3">
        <ChipGroup
          label={t("filters.status")}
          testId="tutor-filter-status"
          value={status}
          options={QUEUE_STATUSES.map((value) => ({ value, label: t(`status.${value}`) }))}
          onChange={setStatus}
        />
      </div>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="tutor-queue">
        {items.map((item) => (
          <RequestRow key={item.requestId} item={item} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** One request: who, where, what kind, how many documents and when. Opening it is the audited read. */
export function RequestRow({ item }: { item: TutorQueueItem }) {
  const t = useTranslations("console.tutors");
  const formatInstant = useFormatInstant();
  return (
    <li data-testid="tutor-request-row" data-status={item.status}>
      <Link href={`/platform/tutors/${item.requestId}`} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3 hover:bg-accent/40">
        <div className="min-w-0 flex-1">
          <p className="font-semibold">{item.displayName}</p>
          <p className="mt-1 flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
            <ToneBadge tone={item.status === "VERIFIED" ? "good" : item.status === "REJECTED" ? "bad" : "neutral"}>
              {t(`status.${knownOr(item.status, [...QUEUE_STATUSES, "DRAFT"], "DRAFT")}`)}
            </ToneBadge>
            <span>{t(`origin.${knownOr(item.origin, ["NEW", "CHANGE"], "NEW")}`)}</span>
            <span>{item.countryCode}</span>
          </p>
        </div>
        <div className="text-end text-sm text-muted-foreground">
          <p>{t("row.documents", { count: item.documentCount ?? 0 })}</p>
          {item.submittedAt ? <p>{t("row.submitted", { when: formatInstant(item.submittedAt) })}</p> : null}
        </div>
      </Link>
    </li>
  );
}

function ListingsList() {
  const t = useTranslations("console.tutors");
  const query = useInfiniteQuery({
    queryKey: tk.listings,
    queryFn: ({ pageParam }) => fetchListingReviews(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: REVIEW_LIST_GC_MS,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-4">
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("emptyListings")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-3" data-testid="tutor-listings">
        {items.map((item) => (
          <ListingCard key={`${item.tutorId}-${item.contentRev}`} item={item} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/**
 * A listing waiting for review: the text and photo of one revision, as plain text. The decision names that revision
 * (409 `tutor.listing_changed` when the tutor changed it meanwhile: the list is refreshed and the new text is read first).
 */
export function ListingCard({ item }: { item: TutorListingReviewItem }) {
  const t = useTranslations("console.tutors");
  const tt = useTranslations("tutors");
  const formatInstant = useFormatInstant();
  const queryClient = useQueryClient();
  const problemText = useProblemText();
  const [dialog, setDialog] = useState<"reject" | "approve" | null>(null);

  const refresh = async () => {
    await queryClient.invalidateQueries({ queryKey: tk.listings });
  };
  const decide = useMutation({
    gcTime: 0,
    mutationFn: async (body: Parameters<typeof decideListing>[1]) => decideListing(item.tutorId ?? "", body),
    onSuccess: async () => {
      setDialog(null);
      await refresh();
    },
    onError: async (error) => {
      if (hasProblemCode(error, "tutor.listing_changed")) {
        setDialog(null);
        await refresh();
      }
    },
  });
  const changed = decide.isError && hasProblemCode(decide.error, "tutor.listing_changed");
  const run = (decision: "APPROVE" | "REJECT", reason: (typeof REASON_CODES)[number] | "") => {
    const result = listingDecisionBody(item.contentRev ?? 0, decision, reason);
    if (result.ok) decide.mutate(result.body);
  };

  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="tutor-listing" data-rev={item.contentRev}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="font-semibold">{item.displayName}</p>
          <p className="text-sm text-muted-foreground">
            {item.countryCode} · {t("listing.revision", { rev: item.contentRev ?? 0 })}
            {item.submittedAt ? ` · ${t("listing.submitted", { when: formatInstant(item.submittedAt) })}` : ""}
          </p>
        </div>
        <ToneBadge tone={verificationTone(item.verificationStatus)}>{tt(`status.verification.${knownOr(item.verificationStatus, VERIFICATION_STATUSES, "UNVERIFIED")}`)}</ToneBadge>
      </div>
      <div className="flex items-start gap-4">
        {item.photoMediaId ? (
          <span className="grid size-24 shrink-0 place-items-center overflow-hidden rounded-2xl bg-muted">
            <MediaImage mediaId={item.photoMediaId} variant="SMALL" alt={t("listing.photoAlt")} width={96} height={96} className="size-full object-cover" fallback={<span className="px-2 text-center text-xs text-muted-foreground">{t("listing.noPhoto")}</span>} />
          </span>
        ) : (
          <span className="grid size-24 shrink-0 place-items-center rounded-2xl bg-muted px-2 text-center text-xs text-muted-foreground">{t("listing.noPhoto")}</span>
        )}
        <div className="min-w-0">
          <p className="text-lg font-bold">{item.headline}</p>
          <p className="whitespace-pre-wrap text-sm">{item.bio}</p>
          {item.yearsExperience != null ? <p className="mt-2 text-sm text-muted-foreground">{t("listing.years", { years: item.yearsExperience })}</p> : null}
          {(item.subjects ?? []).length > 0 ? (
            <p className="mt-1 text-sm text-muted-foreground">
              {t("listing.subjects")}: {(item.subjects ?? []).join(", ")}
            </p>
          ) : null}
          {(item.serviceTexts ?? []).length > 0 ? (
            <div className="mt-2 flex flex-col gap-1" data-testid="tutor-listing-service-texts">
              <p className="text-sm font-semibold">{t("listing.serviceTexts")}</p>
              <ul className="flex list-disc flex-col gap-1 ps-5 text-sm">
                {(item.serviceTexts ?? []).map((text, index) => (
                  <li key={index} className="break-words whitespace-pre-wrap">
                    {text}
                  </li>
                ))}
              </ul>
            </div>
          ) : null}
          {(item.otherContent ?? []).length > 0 ? (
            <div className="mt-3 flex flex-col gap-2" data-testid="tutor-listing-other-content">
              <p className="text-sm font-semibold">{t("listing.otherContent")}</p>
              <ul className="flex flex-col gap-3">
                {(item.otherContent ?? []).map((content, index) => (
                  <li key={content.id ?? index} className="flex items-start gap-3 rounded-xl border p-3 text-sm" data-testid="tutor-listing-other-item">
                    {content.mediaId ? (
                      <span className="grid size-16 shrink-0 place-items-center overflow-hidden rounded-xl bg-muted">
                        <MediaImage mediaId={content.mediaId} variant="SMALL" alt={t("listing.classImageAlt")} width={64} height={64} className="size-full object-cover" fallback={<span className="px-1 text-center text-xs text-muted-foreground">{t("listing.noPhoto")}</span>} />
                      </span>
                    ) : null}
                    <div className="min-w-0">
                      <p className="text-xs text-muted-foreground">{t(`listing.otherKind.${content.kind === "GROUP_CLASS" ? "GROUP_CLASS" : "unknown"}`)}</p>
                      {content.title ? <p className="font-semibold break-words">{content.title}</p> : null}
                      {content.text ? <p className="break-words whitespace-pre-wrap">{content.text}</p> : null}
                    </div>
                  </li>
                ))}
              </ul>
            </div>
          ) : null}
        </div>
      </div>
      {changed ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {t("listing.changed")}
        </p>
      ) : null}
      <div className="flex flex-wrap items-center gap-2">
        <Button type="button" size="sm" onClick={() => setDialog("approve")} data-testid="tutor-listing-approve">
          <CheckIcon className="size-4" aria-hidden />
          {t("listing.approve")}
        </Button>
        <Button type="button" size="sm" variant="outline" onClick={() => setDialog("reject")} data-testid="tutor-listing-reject">
          <XIcon className="size-4" aria-hidden />
          {t("listing.reject")}
        </Button>
        <SuspendControls tutorId={item.tutorId ?? ""} status={item.verificationStatus} onDone={refresh} />
      </div>
      {dialog === "approve" ? (
        <ConfirmDialog
          destructive={false}
          title={t("listing.approveTitle")}
          description={t("listing.approveBody")}
          confirmLabel={t("listing.approveConfirm")}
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
        <ReasonDialog
          icon={XIcon}
          title={t("listing.rejectTitle")}
          description={t("listing.rejectBody")}
          confirmLabel={t("listing.rejectConfirm")}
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
