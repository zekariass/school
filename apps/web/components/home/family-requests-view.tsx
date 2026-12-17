"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { ChevronRightIcon, HouseIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useWhen } from "@/components/lessons/hooks";
import { ChipGroup } from "@/components/moderation/chips";
import { PageHeader } from "@/components/school/page-header";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { HOME_GC_MS, fetchFamilyRequests, hk } from "@/lib/home/queries";
import { currentTimes, requestHref } from "@/lib/home/rules";
import { HOME_STATUSES, type FamilyRequest, type HomeStatus } from "@/lib/home/types";
import { HomeStatusChip, useHomeProblemText } from "./hooks";
import { LessonsSwitch } from "./lessons-switch";

/**
 * "My home requests" (`/tutoring/home-requests`): the family's requests to tutors who come to the learner's home, one status at a
 * time when the person filters (the API's own `status`, keyset paged). It sits beside "Online lessons" in My lessons. A row is a link
 * to the request with its status chip; the child's first name and the times live in TanStack memory for three minutes after the
 * screen is left. No price anywhere: the payment is arranged with the tutor.
 */
export function FamilyRequestsView() {
  return <TutoringArea>{() => <Requests />}</TutoringArea>;
}

function Requests() {
  const t = useTranslations("home.list");
  const ts = useTranslations("home.status");
  const problemText = useHomeProblemText();
  const [status, setStatus] = useState<HomeStatus | "">("");
  const query = useInfiniteQuery({
    queryKey: hk.familyList(status || undefined),
    queryFn: ({ pageParam }) => fetchFamilyRequests(status || undefined, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: HOME_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-6" data-testid="home-requests">
      <PageHeader icon={HouseIcon} title={t("title")} description={t("subtitle")} />
      <LessonsSwitch current="home" />
      <div className="rounded-2xl border bg-card p-3">
        <ChipGroup<HomeStatus | "">
          label={t("filter")}
          testId="home-status-filter"
          value={status}
          options={[{ value: "", label: t("all") }, ...HOME_STATUSES.map((value) => ({ value, label: ts(value) }))]}
          onChange={setStatus}
        />
      </div>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? (
        <EmptyNotice
          icon={HouseIcon}
          action={
            <Button asChild className="min-h-11">
              <Link href="/tutor-directory">{t("find")}</Link>
            </Button>
          }
        >
          {status ? t("emptyFiltered") : t("empty")}
        </EmptyNotice>
      ) : null}
      <ul className="flex flex-col gap-3" data-testid="home-requests-list">
        {items.map((request) => (
          <RequestRow key={request.id} request={request} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** One request: the tutor, the child's first name, the status and the first time that applies (in the person's own zone). */
export function RequestRow({ request }: { request: FamilyRequest }) {
  const t = useTranslations("home.list");
  const tt = useTranslations("home.times");
  const when = useWhen();
  const times = currentTimes(request);
  const first = times.times[0];
  return (
    <li className="rounded-2xl border bg-card" data-testid="home-request-row" data-status={request.status}>
      <Link href={requestHref(request.id ?? "")} className="flex flex-wrap items-center gap-3 p-4">
        <div className="min-w-0 flex-1">
          <p className="font-semibold break-words">{t("with", { tutor: request.tutorName ?? "" })}</p>
          <p className="mt-0.5 text-sm text-muted-foreground">
            {request.learner?.firstName ? t("for", { name: request.learner.firstName }) : ""}
            {first ? `${request.learner?.firstName ? " · " : ""}${t(`first.${times.kind}`, { when: when.range(first.startsAt, first.endsAt) })}` : ""}
          </p>
          {first ? (
            <p className="text-xs text-muted-foreground" data-testid="home-row-zone">
              {tt("yourZone", { zone: when.zoneName(first.startsAt) })}
            </p>
          ) : null}
        </div>
        <HomeStatusChip status={request.status} />
        <ChevronRightIcon className="size-5 text-muted-foreground rtl:rotate-180" aria-hidden />
      </Link>
    </li>
  );
}
