"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { ChevronRightIcon, FileSearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { StatusChip, useAmount, useWhen } from "@/components/lessons/hooks";
import { ChipGroup } from "@/components/moderation/chips";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Link } from "@/i18n/navigation";
import { P } from "@/lib/console/permissions";
import { OPS_GC_MS, fetchOpsBookings, lk } from "@/lib/lessons/queries";
import { shortId } from "@/lib/lessons/ops";
import { referenceOf } from "@/lib/lessons/rules";
import { BOOKING_STATUSES, type PlatformBooking } from "@/lib/lessons/types";
import { useCan } from "./console-context";
import { ProblemNotice } from "./problem-notice";
import { SECTION_ICONS } from "./section-icons";
import { EmptyNotice, LoadMore, LoadingRows } from "./states";

const CANCELLED_BY = ["FAMILY", "TUTOR", "PLATFORM"] as const;

/**
 * `/platform/tutoring/bookings`: every individual lesson, by status and by who cancelled, latest start first (keyset paged).
 * A row holds ids, times, money and a state, never a name; the booking's page is where a dispute's words are read (one audited,
 * rate-limited read). Lists stay in memory for a minute after the screen is left.
 */
export function OpsBookingsView() {
  const manage = useCan(P.tutoringManage);
  const finance = useCan(P.tutoringFinance);
  if (!manage && !finance) return <NothingHere homeHref="/platform" />;
  return <Bookings />;
}

function Bookings() {
  const t = useTranslations("lessons.ops");
  const tc = useTranslations("lessons.cancelledBy");
  const ts = useTranslations("lessons.status");
  const [status, setStatus] = useState("");
  const [cancelledBy, setCancelledBy] = useState("");
  const filters = { ...(status ? { status } : {}), ...(cancelledBy ? { cancelledBy } : {}) };
  const query = useInfiniteQuery({
    queryKey: lk.opsBookings(filters),
    queryFn: ({ pageParam }) => fetchOpsBookings(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: OPS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.tutoringBookings} title={t("bookings.title")} description={t("bookings.subtitle")} />
      <div className="flex flex-col gap-3 rounded-2xl border bg-card p-3">
        <ChipGroup<string>
          label={t("filters.status")}
          testId="ops-filter-status"
          value={status}
          options={[{ value: "", label: t("filters.any") }, ...BOOKING_STATUSES.map((value) => ({ value, label: ts(value) }))]}
          onChange={setStatus}
        />
        <ChipGroup<string>
          label={t("filters.cancelledBy")}
          testId="ops-filter-cancelled"
          value={cancelledBy}
          options={[{ value: "", label: t("filters.any") }, ...CANCELLED_BY.map((value) => ({ value, label: tc(value) }))]}
          onChange={setCancelledBy}
        />
      </div>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("bookings.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="ops-bookings">
        {items.map((booking) => (
          <BookingRow key={booking.id} booking={booking} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** One booking: when (in the display zone), the state, the money and the ids' beginnings. No names. */
export function BookingRow({ booking }: { booking: PlatformBooking }) {
  const t = useTranslations("lessons.ops");
  const when = useWhen();
  const amount = useAmount();
  const reference = referenceOf(booking.reference);
  return (
    <li data-testid="ops-booking-row" data-status={booking.status}>
      <Link href={`/platform/tutoring/bookings/${booking.id}`} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3 hover:bg-accent/40">
        <div className="min-w-0 flex-1">
          <p className="font-semibold">{when.range(booking.startsAt, booking.endsAt)}</p>
          <p className="mt-1 text-sm text-muted-foreground">
            {reference ? (
              <span className="font-mono font-semibold text-foreground" data-testid="ops-booking-reference">
                {reference} ·{" "}
              </span>
            ) : null}
            {t("row.ids", { booking: shortId(booking.id), tutor: shortId(booking.tutorId) })}
            {booking.countryCode ? ` · ${booking.countryCode}` : ""}
          </p>
        </div>
        <div className="flex items-center gap-3 text-sm">
          <span className="font-semibold tabular-nums">{amount(booking.priceMinor, booking.currencyCode)}</span>
          {booking.dispute && booking.dispute.status !== "DECIDED" ? <span className="rounded-full bg-destructive/10 px-2 py-0.5 text-xs font-semibold text-destructive">{t("row.dispute")}</span> : null}
          <StatusChip status={booking.status} />
          <ChevronRightIcon className="size-5 text-muted-foreground rtl:rotate-180" aria-hidden />
        </div>
      </Link>
    </li>
  );
}
