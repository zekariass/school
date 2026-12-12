"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { ChevronRightIcon, UsersIcon, VideoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { DocumentLink } from "@/components/document-link";
import { LessonsSwitch } from "@/components/home/lessons-switch";
import { useNow, useWhen } from "@/components/lessons/hooks";
import { ChipGroup } from "@/components/moderation/chips";
import { PageHeader } from "@/components/school/page-header";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { GROUPS_GC_MS, fetchEnrolments, gk, type EnrolmentScope } from "@/lib/groups/queries";
import { GROUP_LIST_HREF, enrolmentHref, groupClassroomLink, nextSessionOf, sessionJoinState, sessionProgress } from "@/lib/groups/rules";
import type { GroupEnrolment } from "@/lib/groups/types";
import { EnrolmentChip } from "./parts";
import { PlacesList } from "./places-list";

/**
 * The family's group classes (`/tutoring/group-enrolments`, the third page of "My lessons"): upcoming (held or paid) and past
 * enrolments, one scope at a time (the API's own, keyset paged). A row names the class, the child (first name), the tutor, the
 * state and, for a paid one, the next session in the person's zone with Join once it is open. Everything shown lives in
 * TanStack memory for three minutes after the screen is left.
 */
export function EnrolmentsView({ now: nowOverride }: { now?: number }) {
  return <TutoringArea>{() => <List {...(nowOverride !== undefined ? { now: nowOverride } : {})} />}</TutoringArea>;
}

function List({ now: nowOverride }: { now?: number }) {
  const t = useTranslations("groupClasses.list");
  const problemText = useProblemText();
  const [scope, setScope] = useState<EnrolmentScope>("UPCOMING");
  const now = useNow(30_000, true, nowOverride);
  const query = useInfiniteQuery({
    queryKey: gk.enrolments(scope),
    queryFn: ({ pageParam }) => fetchEnrolments(scope, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: GROUPS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-6" data-testid="group-enrolments">
      <PageHeader icon={UsersIcon} title={t("title")} description={t("subtitle")} />
      <LessonsSwitch current="group" />
      <div className="flex flex-col gap-3 rounded-2xl border bg-card p-3">
        <ChipGroup<EnrolmentScope>
          label={t("scope")}
          testId="enrolments-scope"
          value={scope}
          options={[
            { value: "UPCOMING", label: t("upcoming") },
            { value: "PAST", label: t("past") },
          ]}
          onChange={setScope}
        />
      </div>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      <PlacesList scope={scope} />
      {query.isSuccess && items.length === 0 ? (
        <EmptyNotice
          icon={UsersIcon}
          action={
            scope === "UPCOMING" ? (
              <Button asChild className="min-h-11">
                <Link href={GROUP_LIST_HREF}>{t("find")}</Link>
              </Button>
            ) : undefined
          }
        >
          {scope === "UPCOMING" ? t("emptyUpcoming") : t("emptyPast")}
        </EmptyNotice>
      ) : null}
      <ul className="flex flex-col gap-3" data-testid="enrolments-list">
        {items.map((enrolment) => (
          <EnrolmentRow key={enrolment.id} enrolment={enrolment} now={now} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** One enrolment: the class, the child, the tutor, the state, the next session and its progress; Join while a session is open. */
export function EnrolmentRow({ enrolment, now }: { enrolment: GroupEnrolment; now: number }) {
  const t = useTranslations("groupClasses.list");
  const when = useWhen();
  const next = nextSessionOf(enrolment.sessions, now);
  const progress = sessionProgress(enrolment.sessions);
  const paid = enrolment.status === "CONFIRMED" || enrolment.status === "COMPLETED";
  const open = next ? sessionJoinState(next, now) === "open" : false;
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="enrolment-row" data-status={enrolment.status}>
      <Link href={enrolmentHref(enrolment.id ?? "")} className="flex flex-wrap items-center gap-3">
        <div className="min-w-0 flex-1">
          <p className="font-semibold break-words">{enrolment.classTitle}</p>
          <p className="mt-0.5 text-sm text-muted-foreground">
            {t("with", { tutor: enrolment.tutor?.displayName ?? "" })}
            {enrolment.learner?.firstName ? ` · ${t("for", { name: enrolment.learner.firstName })}` : ""}
          </p>
          {next ? (
            <p className="mt-1 text-sm text-muted-foreground" data-testid="enrolment-next">
              {t("next", { when: when.range(next.startsAt, next.endsAt) })}
            </p>
          ) : null}
          {paid && progress.total > 0 ? <p className="text-sm text-muted-foreground">{t("progress", { done: progress.done, total: progress.total })}</p> : null}
        </div>
        <EnrolmentChip status={enrolment.status} />
        <ChevronRightIcon className="size-5 text-muted-foreground rtl:rotate-180" aria-hidden />
      </Link>
      {paid && next && open ? (
        <Button asChild className="min-h-12 self-start" data-testid="row-join">
          <DocumentLink href={groupClassroomLink(next.id ?? "", "family")}>
            <VideoIcon aria-hidden />
            {t("join")}
          </DocumentLink>
        </Button>
      ) : null}
    </li>
  );
}
