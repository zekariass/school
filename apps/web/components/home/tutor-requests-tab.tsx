"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { ChevronRightIcon, HouseIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useWhen } from "@/components/lessons/hooks";
import { ChipGroup } from "@/components/moderation/chips";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { HOME_GC_MS, fetchTutorRequests, hk } from "@/lib/home/queries";
import { currentTimes, tutorRequestHref } from "@/lib/home/rules";
import { HOME_STATUSES, type HomeStatus, type TutorRequest } from "@/lib/home/types";
import { HomeStatusChip, useAgeBandText, useHomeProblemText } from "./hooks";
import { PaymentNote } from "./payment-note";

/**
 * The tutor's "Home requests" tab: families asking the tutor to come to the learner's home, one status at a time (the API's own
 * `status`, keyset paged). A row shows the learner as the API sends it to a tutor, a first name, an age band and a grade, and
 * nothing about who the family is; a request that ended shows no learner at all. The words of the family live in TanStack memory
 * for three minutes after the screen is left. No price anywhere.
 */
export function TutorRequestsTab() {
  const t = useTranslations("home.tutorList");
  const ts = useTranslations("home.status");
  const problemText = useHomeProblemText();
  const [status, setStatus] = useState<HomeStatus | "">("");
  const query = useInfiniteQuery({
    queryKey: hk.tutorList(status || undefined),
    queryFn: ({ pageParam }) => fetchTutorRequests(status || undefined, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: HOME_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-home-requests">
      <Card>
        <CardHeader>
          <CardTitle>{t("title")}</CardTitle>
          <CardDescription>{t("hint")}</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <PaymentNote />
          <ChipGroup<HomeStatus | "">
            label={t("filter")}
            testId="tutor-home-status-filter"
            value={status}
            options={[{ value: "", label: t("all") }, ...HOME_STATUSES.map((value) => ({ value, label: ts(value) }))]}
            onChange={setStatus}
          />
          {query.isPending ? <LoadingRows rows={3} /> : null}
          {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
          {query.isSuccess && items.length === 0 ? <EmptyNotice icon={HouseIcon}>{status ? t("emptyFiltered") : t("empty")}</EmptyNotice> : null}
          <ul className="flex flex-col gap-3" data-testid="tutor-home-list">
            {items.map((request) => (
              <TutorRequestRow key={request.id} request={request} />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </CardContent>
      </Card>
    </div>
  );
}

/** One request of the tutor: the learner (first name, age band, grade) when the API sends one, the first time that applies, and the state. */
export function TutorRequestRow({ request }: { request: TutorRequest }) {
  const t = useTranslations("home.tutorList");
  const td = useTranslations("home.list");
  const tt = useTranslations("home.times");
  const ageText = useAgeBandText();
  const when = useWhen();
  const learner = request.learner;
  const times = currentTimes(request);
  const first = times.times[0];
  const detail = [learner?.ageBand ? ageText(learner.ageBand) : "", learner?.gradeLabel ?? ""].filter(Boolean).join(" · ");
  return (
    <li className="rounded-2xl border bg-card" data-testid="tutor-home-row" data-status={request.status}>
      <Link href={tutorRequestHref(request.id ?? "")} className="flex flex-wrap items-center gap-3 p-4">
        <div className="min-w-0 flex-1">
          <p className="font-semibold break-words" data-testid="tutor-home-row-learner">
            {learner?.firstName ?? t("withheld")}
            {detail ? <span className="font-normal text-muted-foreground"> · {detail}</span> : null}
          </p>
          {first ? <p className="mt-0.5 text-sm text-muted-foreground">{td(`firstTutor.${times.kind}`, { when: when.range(first.startsAt, first.endsAt) })}</p> : null}
          {first ? (
            <p className="text-xs text-muted-foreground" data-testid="tutor-home-row-zone">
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
