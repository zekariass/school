"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { ChevronRightIcon, FileSearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useAmount, useNow, useWhen } from "@/components/lessons/hooks";
import { ChipGroup } from "@/components/moderation/chips";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Link } from "@/i18n/navigation";
import { P } from "@/lib/console/permissions";
import { GROUPS_OPS_GC_MS, fetchOpsGroupDisputes, gk } from "@/lib/groups/queries";
import { oldestOpenDays, opsGroupDisputeHref, shortId } from "@/lib/groups/rules";
import type { GroupDisputeStatus, PlatformGroupDispute } from "@/lib/groups/types";
import { referenceOf } from "@/lib/lessons/rules";
import { useCan } from "./console-context";
import { ProblemNotice } from "./problem-notice";
import { SECTION_ICONS } from "./section-icons";
import { EmptyNotice, LoadMore, LoadingRows } from "./states";

const STATUSES: readonly GroupDisputeStatus[] = ["OPEN", "DECIDED"];

/**
 * `/platform/tutoring/group-disputes` (M47c): families' disputes of held group sessions, next to the lessons' disputes (which are
 * bookings in the state DISPUTED). Open ones first by default, oldest first (keyset paged). A row holds ids, the session's number,
 * the share and a state, never a name and never the family's note: the note is read on the dispute's own page (one audited,
 * rate-limited read). Operations only (`platform.tutoring.manage`); lists stay in memory a minute after the screen is left.
 */
export function OpsGroupDisputesView() {
  const manage = useCan(P.tutoringManage);
  if (!manage) return <NothingHere homeHref="/platform" />;
  return <Disputes />;
}

function Disputes() {
  const t = useTranslations("groupClasses.disputes");
  const [status, setStatus] = useState<string>("OPEN");
  const filters = status ? { status } : {};
  const query = useInfiniteQuery({
    queryKey: gk.opsDisputes(filters),
    queryFn: ({ pageParam }) => fetchOpsGroupDisputes((status || undefined) as GroupDisputeStatus | undefined, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: GROUPS_OPS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items ?? []) ?? [];
  // The queue of open disputes is oldest first: its first row says how long the oldest one has been waiting (an open dispute holds money).
  const oldest = status === "OPEN" ? items[0]?.openedAt : undefined;
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.tutoringGroupDisputes} title={t("title")} description={t("subtitle")} />
      <div className="flex flex-col gap-3 rounded-2xl border bg-card p-3">
        <ChipGroup<string>
          label={t("filters.status")}
          testId="group-disputes-filter"
          value={status}
          options={[{ value: "", label: t("filters.any") }, ...STATUSES.map((value) => ({ value, label: t(`status.${value}`) }))]}
          onChange={setStatus}
        />
      </div>
      {oldest ? <OldestOpen openedAt={oldest} /> : null}
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="group-disputes">
        {items.map((dispute) => (
          <DisputeRow key={dispute.id} dispute={dispute} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** How long the oldest open dispute has waited, in whole days (and when it was reported, in the display zone). */
function OldestOpen({ openedAt }: { openedAt: string }) {
  const t = useTranslations("groupClasses.disputes");
  const when = useWhen();
  const now = useNow(60_000, true);
  const days = oldestOpenDays(openedAt, now);
  return (
    <p className="rounded-2xl border bg-card p-3 text-sm" role="status" data-testid="group-disputes-oldest" data-days={days}>
      {t("oldest", { days, when: `${when.day(openedAt)}, ${when.clock(openedAt)}` })}
    </p>
  );
}

/** One dispute: when it was opened (in the display zone), the session's number, the share, the reason code and the state. */
export function DisputeRow({ dispute }: { dispute: PlatformGroupDispute }) {
  const t = useTranslations("groupClasses.disputes");
  const tr = useTranslations("lessons.reasons.dispute");
  const when = useWhen();
  const amount = useAmount();
  const reference = referenceOf(dispute.reference);
  const open = dispute.status !== "DECIDED";
  return (
    <li data-testid="group-dispute-row" data-status={dispute.status}>
      <Link href={opsGroupDisputeHref(dispute.id ?? "")} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3 hover:bg-accent/40">
        <div className="min-w-0 flex-1">
          <p className="font-semibold">
            {t("row.session", { number: dispute.sessionSeq ?? 0 })}
            {dispute.openedAt ? ` · ${t("row.opened", { when: `${when.day(dispute.openedAt)}, ${when.clock(dispute.openedAt)}` })}` : ""}
          </p>
          <p className="mt-1 text-sm text-muted-foreground">
            {reference ? <span className="font-mono font-semibold text-foreground">{reference} · </span> : null}
            {t("row.ids", { enrolment: shortId(dispute.enrolmentId), tutor: shortId(dispute.tutorId) })}
            {dispute.reasonCode ? ` · ${tr(dispute.reasonCode)}` : ""}
          </p>
        </div>
        <div className="flex items-center gap-3 text-sm">
          <span className="font-semibold tabular-nums">{amount(dispute.shareMinor, dispute.currencyCode)}</span>
          <span className={open ? "rounded-full bg-destructive/10 px-2 py-0.5 text-xs font-semibold text-destructive" : "rounded-full bg-muted px-2 py-0.5 text-xs font-semibold"}>
            {t(`status.${open ? "OPEN" : "DECIDED"}`)}
          </span>
          <ChevronRightIcon className="size-5 text-muted-foreground rtl:rotate-180" aria-hidden />
        </div>
      </Link>
    </li>
  );
}
