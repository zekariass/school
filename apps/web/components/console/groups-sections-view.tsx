"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, ChevronRightIcon, FileSearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { SectionChip } from "@/components/groups/parts";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { ChipGroup } from "@/components/moderation/chips";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Link } from "@/i18n/navigation";
import { P } from "@/lib/console/permissions";
import { GROUPS_OPS_GC_MS, fetchOpsSections, gk } from "@/lib/groups/queries";
import { firstInstantOf, opsSectionHref, shortId } from "@/lib/groups/rules";
import { SECTION_STATUSES, type PlatformSection } from "@/lib/groups/types";
import { useCan } from "./console-context";
import { ProblemNotice } from "./problem-notice";
import { SECTION_ICONS } from "./section-icons";
import { EmptyNotice, LoadMore, LoadingRows } from "./states";

/**
 * `/platform/tutoring/groups`: every weekly time of every group class, by state (keyset paged). A row holds ids, the first day,
 * seats and money, never a name; the section's page lists its sessions and enrolments and is where a time or an enrolment is
 * cancelled. Lists stay in memory for a minute after the screen is left.
 */
export function OpsGroupSectionsView() {
  const manage = useCan(P.tutoringManage);
  const finance = useCan(P.tutoringFinance);
  if (!manage && !finance) return <NothingHere homeHref="/platform" />;
  return <Sections />;
}

function Sections() {
  const t = useTranslations("groupClasses.ops");
  const ts = useTranslations("groupClasses.sectionStatus");
  const [status, setStatus] = useState("");
  const filters = status ? { status } : {};
  const query = useInfiniteQuery({
    queryKey: gk.opsSections(filters),
    queryFn: ({ pageParam }) => fetchOpsSections(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: GROUPS_OPS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className={pageContainerClass("wide")}>
      <Link href="/platform/marketplace/classes" className="inline-flex min-h-11 w-fit items-center gap-2 text-sm font-semibold text-muted-foreground hover:text-foreground" data-testid="ops-groups-back">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("toMarketplace")}
      </Link>
      <PageHeader icon={SECTION_ICONS.marketplace} title={t("title")} description={t("subtitle")} />
      <div className="flex flex-col gap-3 rounded-2xl border bg-card p-3">
        <ChipGroup<string>
          label={t("filters.status")}
          testId="ops-group-status"
          value={status}
          options={[{ value: "", label: t("filters.any") }, ...SECTION_STATUSES.map((value) => ({ value, label: ts(value) }))]}
          onChange={setStatus}
        />
      </div>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="ops-group-sections">
        {items.map((section) => (
          <SectionRow key={section.id} section={section} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** One weekly time: the first day, the state, the seats and the money, and the beginnings of its ids. No names. */
export function SectionRow({ section }: { section: PlatformSection }) {
  const t = useTranslations("groupClasses.ops");
  const amount = useAmount();
  const when = useWhen();
  return (
    <li data-testid="ops-group-row" data-status={section.status}>
      <Link href={opsSectionHref(section.id ?? "")} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3 hover:bg-accent/40">
        <div className="min-w-0 flex-1">
          <p className="font-semibold">{when.range(firstInstantOf(section), undefined) || (section.firstSessionOn ?? "")}</p>
          <p className="mt-1 text-sm text-muted-foreground">
            {t("row.ids", { section: shortId(section.id), tutor: shortId(section.tutorId) })}
            {section.countryCode ? ` · ${section.countryCode}` : ""}
          </p>
          <p className="text-sm text-muted-foreground">{t("row.seats", { taken: section.seatsTaken ?? 0, min: section.minLearners ?? 0, max: section.maxLearners ?? 0, paid: section.confirmed ?? 0 })}</p>
        </div>
        <div className="flex items-center gap-3 text-sm">
          <span className="font-semibold tabular-nums">{amount(section.pricePerSessionMinor, section.currencyCode)}</span>
          {(section.tutorCancellations ?? 0) > 0 ? <span className="rounded-full bg-destructive/10 px-2 py-0.5 text-xs font-semibold text-destructive">{t("row.tutorCancellations", { count: section.tutorCancellations ?? 0 })}</span> : null}
          <SectionChip status={section.status} />
          <ChevronRightIcon className="size-5 text-muted-foreground rtl:rotate-180" aria-hidden />
        </div>
      </Link>
    </li>
  );
}
