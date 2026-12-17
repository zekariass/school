"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { CalendarCheckIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { ChipGroup } from "@/components/moderation/chips";
import { ServiceKindLabel } from "@/components/tutoring/service-kind";
import { useProblemText } from "@/components/tutors/shared";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { LESSONS_GC_MS, fetchLessons, lk, type LessonScope } from "@/lib/lessons/queries";
import { isReportableLesson, knownStatus, referenceOf } from "@/lib/lessons/rules";
import type { Lesson } from "@/lib/lessons/types";
import { StatusChip, useNow, useWhen } from "./hooks";
import { CancelLesson, JoinControls } from "./lesson-actions";
import { ReportLesson } from "./report-lesson";

const AGE_BANDS = ["UNDER_6", "AGE_6_TO_9", "AGE_10_TO_12", "AGE_13_TO_15", "AGE_16_TO_17", "MINOR", "ADULT"] as const;

/**
 * The tutor's lessons: the paid lessons to come and the past ones (the API's `UPCOMING` and `PAST`, keyset paged). A learner is
 * shown as the API sends it to a tutor: a first name, an age band and a grade, nothing else. A tutor joins as the host from ten
 * minutes before and may cancel a paid lesson at any time with a reason from the tutor's list (the family is refunded in full
 * and the cancellation is counted on the tutor's record, which the cancel dialog says).
 */
export function TutorLessonsTab({ now: nowOverride }: { now?: number }) {
  const t = useTranslations("lessons.tutor");
  const problemText = useProblemText();
  const [scope, setScope] = useState<LessonScope>("UPCOMING");
  const now = useNow(30_000, true, nowOverride);
  const query = useInfiniteQuery({
    queryKey: lk.tutorList(scope),
    queryFn: ({ pageParam }) => fetchLessons(scope, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: LESSONS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-lessons">
      <Card>
        <CardHeader>
          <CardTitle>{t("title")}</CardTitle>
          <CardDescription>{t("hint")}</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <ChipGroup<LessonScope>
            label={t("scope")}
            testId="tutor-lessons-scope"
            value={scope}
            options={[
              { value: "UPCOMING", label: t("upcoming") },
              { value: "PAST", label: t("past") },
            ]}
            onChange={setScope}
          />
          {query.isPending ? <LoadingRows rows={3} /> : null}
          {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
          {query.isSuccess && items.length === 0 ? <EmptyNotice icon={CalendarCheckIcon}>{scope === "UPCOMING" ? t("emptyUpcoming") : t("emptyPast")}</EmptyNotice> : null}
          <ul className="flex flex-col gap-3" data-testid="tutor-lessons-list">
            {items.map((lesson) => (
              <TutorLessonRow key={lesson.id} lesson={lesson} now={now} />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </CardContent>
      </Card>
    </div>
  );
}

/** One lesson of the tutor: when (in the tutor's zone), the learner (first name, age band, grade), kind, length and status. */
export function TutorLessonRow({ lesson, now }: { lesson: Lesson; now: number }) {
  const t = useTranslations("lessons.tutor");
  const tb = useTranslations("lessons.ageBand");
  const when = useWhen();
  const learner = lesson.learner;
  const band = AGE_BANDS.find((b) => b === learner?.ageBand);
  const detail = [band ? tb(band) : "", learner?.gradeLabel ?? ""].filter(Boolean).join(" · ");
  const status = knownStatus(lesson.status);
  const paid = status === "CONFIRMED" || status === "IN_PROGRESS";
  const reference = referenceOf(lesson.reference);
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="tutor-lesson-row" data-status={status}>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="font-semibold">{when.range(lesson.startsAt, lesson.endsAt)}</p>
          <p className="mt-0.5 text-sm" data-testid="tutor-lesson-learner">
            {learner?.firstName}
            {detail ? <span className="text-muted-foreground"> · {detail}</span> : null}
          </p>
          <p className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted-foreground">
            <ServiceKindLabel kind={lesson.mediaFormat === "AUDIO" ? "ONLINE_AUDIO" : "ONLINE_VIDEO"} />
            <span>{t("minutes", { minutes: lesson.durationMinutes ?? 0 })}</span>
            {reference ? (
              <span className="font-mono text-xs" data-testid="tutor-lesson-reference">
                {reference}
              </span>
            ) : null}
          </p>
        </div>
        <StatusChip status={status} />
      </div>
      {paid ? (
        <div className="flex flex-col gap-3">
          <JoinControls lesson={lesson} role="tutor" now={now} />
          {lesson.capabilities?.canCancel && lesson.id ? <CancelLesson id={lesson.id} role="tutor" /> : null}
        </div>
      ) : null}
      {isReportableLesson(status) && lesson.id ? (
        <div className="flex">
          <ReportLesson bookingId={lesson.id} />
        </div>
      ) : null}
    </li>
  );
}
