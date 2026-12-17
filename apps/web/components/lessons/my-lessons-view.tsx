"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { CalendarCheckIcon, ChevronRightIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { OnlineLessonsSwitch } from "@/components/home/lessons-switch";
import { ChipGroup } from "@/components/moderation/chips";
import { PageHeader } from "@/components/school/page-header";
import { ServiceKindLabel } from "@/components/tutoring/service-kind";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { LESSONS_GC_MS, fetchBookings, lk, type LessonScope } from "@/lib/lessons/queries";
import { GROUP_LIST_HREF } from "@/lib/groups/rules";
import { learnerFilterOptions, lessonHref, referenceOf } from "@/lib/lessons/rules";
import type { Booking } from "@/lib/lessons/types";
import { LEARNERS_GC_MS, OWN_STALE_MS, fetchLearners, tgk } from "@/lib/tutoring/queries";
import { StatusChip, useNow, useWhen } from "./hooks";
import { JoinControls } from "./lesson-actions";

/**
 * "My lessons": the family's upcoming and past lessons, one scope at a time (the API's `UPCOMING` and `PAST`, keyset paged) and,
 * when the adult has several learners, one child at a time. A row is a link to the lesson with its status chip; a paid lesson
 * that is about to start carries "Join". Everything shown (a child's first name, a tutor's name) lives in TanStack memory
 * for three minutes after the screen is left.
 */
export function MyLessonsView({ now: nowOverride }: { now?: number }) {
  return <TutoringArea>{() => <Lessons {...(nowOverride !== undefined ? { now: nowOverride } : {})} />}</TutoringArea>;
}

function Lessons({ now: nowOverride }: { now?: number }) {
  const t = useTranslations("lessons.list");
  const problemText = useProblemText();
  const [scope, setScope] = useState<LessonScope>("UPCOMING");
  const [learnerId, setLearnerId] = useState("");
  const now = useNow(30_000, true, nowOverride);
  const learners = useQuery({ queryKey: tgk.learners, queryFn: fetchLearners, gcTime: LEARNERS_GC_MS, staleTime: OWN_STALE_MS, refetchOnWindowFocus: false, retry: false });
  const filters = learnerFilterOptions(learners.data?.items);
  const chosen = filters.some((f) => f.id === learnerId) ? learnerId : "";
  const query = useInfiniteQuery({
    queryKey: lk.list(scope, chosen || undefined),
    queryFn: ({ pageParam }) => fetchBookings(scope, chosen || undefined, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: LESSONS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-6" data-testid="my-lessons">
      <PageHeader icon={CalendarCheckIcon} title={t("title")} description={t("subtitle")} />
      <OnlineLessonsSwitch />
      <div className="flex flex-col gap-3 rounded-2xl border bg-card p-3">
        <ChipGroup<LessonScope>
          label={t("scope")}
          testId="lessons-scope"
          value={scope}
          options={[
            { value: "UPCOMING", label: t("upcoming") },
            { value: "PAST", label: t("past") },
          ]}
          onChange={setScope}
        />
        {filters.length > 1 ? (
          <ChipGroup<string>
            label={t("learner")}
            testId="lessons-learner"
            value={chosen}
            options={[{ value: "", label: t("allLearners") }, ...filters.map((f) => ({ value: f.id, label: f.name }))]}
            onChange={setLearnerId}
          />
        ) : null}
      </div>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? (
        <EmptyNotice
          icon={CalendarCheckIcon}
          action={
            scope === "UPCOMING" ? (
              <div className="flex flex-wrap justify-center gap-2">
                <Button asChild className="min-h-11">
                  <Link href="/tutor-directory">{t("find")}</Link>
                </Button>
                <Button asChild variant="outline" className="min-h-11">
                  <Link href={GROUP_LIST_HREF}>{t("findGroup")}</Link>
                </Button>
              </div>
            ) : undefined
          }
        >
          {scope === "UPCOMING" ? t("emptyUpcoming") : t("emptyPast")}
        </EmptyNotice>
      ) : null}
      <ul className="flex flex-col gap-3" data-testid="lessons-list">
        {items.map((booking) => (
          <LessonRow key={booking.id} booking={booking} now={now} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** One lesson in the list: when (in the person's zone), tutor, child, kind and length, the status chip and, near the start, Join. */
export function LessonRow({ booking, now }: { booking: Booking; now: number }) {
  const t = useTranslations("lessons.list");
  const when = useWhen();
  const id = booking.id ?? "";
  const reference = referenceOf(booking.reference);
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="lesson-row" data-status={booking.status}>
      <Link href={lessonHref(id)} className="group flex flex-wrap items-center gap-3">
        <div className="min-w-0 flex-1">
          <p className="font-semibold">{when.range(booking.startsAt, booking.endsAt)}</p>
          <p className="mt-0.5 text-sm text-muted-foreground">
            {t("with", { tutor: booking.tutor?.displayName ?? "" })}
            {booking.learner?.firstName ? ` · ${t("for", { name: booking.learner.firstName })}` : ""}
          </p>
          <p className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted-foreground">
            <ServiceKindLabel kind={booking.mediaFormat === "AUDIO" ? "ONLINE_AUDIO" : "ONLINE_VIDEO"} />
            <span>{t("minutes", { minutes: booking.durationMinutes ?? 0 })}</span>
            {reference ? (
              <span className="font-mono text-xs" data-testid="lesson-row-reference">
                {reference}
              </span>
            ) : null}
          </p>
        </div>
        <StatusChip status={booking.status} />
        <ChevronRightIcon className="size-5 text-muted-foreground rtl:rotate-180" aria-hidden />
      </Link>
      {booking.status === "CONFIRMED" || booking.status === "IN_PROGRESS" ? <JoinControls lesson={booking} role="family" now={now} /> : null}
    </li>
  );
}
