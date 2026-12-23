"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { SearchIcon, UsersIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { findCountry } from "@school/validation/country";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useWhen } from "@/components/lessons/hooks";
import { PageHeader } from "@/components/school/page-header";
import { GroupFilters } from "@/components/groups/group-filters";
import { useAgesText } from "@/components/groups/parts";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { hasProblemCode } from "@/lib/console/errors";
import { EMPTY_GROUP_FILTERS, isFullTime, soonestFirst, toGroupParams, type GroupFilterDraft } from "@/lib/groups/rules";
import { GROUP_COUNTED_READ, gk, searchGroupClasses, type GroupSearchParams } from "@/lib/groups/queries";
import type { GroupClassCard } from "@/lib/groups/types";
import { metaQuery } from "@/lib/meta-query";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchCurriculum } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities } from "@/lib/tutor-directory/types";
import { localName } from "@/lib/tutor-directory/view";
import type { GroupClassCardModel } from "@/lib/tutoring/group-classes";
import { cn } from "@/lib/utils";
import { ActiveFilterChips, type FilterChip } from "./active-filter-chips";
import { GroupClassCard as Card } from "./group-class-card";
import { TutoringArea } from "./tutoring-area";
import { useResultsAnnouncement } from "./use-results-announcement";
import { ChipCheck } from "@/components/ui/chip";

/** The most cards one search page shows (the API's own maximum is 20). */
const PAGE = 20;
/** The subject chips above the results. */
const CHIP_LIMIT = 12;

/**
 * "Group classes" (`/tutoring/group-classes`): search words, subject chips, a filter column and a grid of the classes that take
 * enrolments now, as the API lists them (relevance, then a daily rotation: never money; no total, no ratings). Filters live in
 * this component's state only and a search is asked for with the button or a chip: the API counts searches. A tutor's
 * VERIFIED badge shows only when the API says so. Nothing about a search is in the address, storage or the title.
 */
export function GroupClassesView() {
  return <TutoringArea>{(capabilities) => <GroupClasses capabilities={capabilities} />}</TutoringArea>;
}

function GroupClasses({ capabilities }: { capabilities: DirectoryCapabilities }) {
  const t = useTranslations("tutoring.groups");
  const tf = useTranslations("tutorDirectory.filters");
  const problemText = useProblemText();
  const locale = useLocale();
  const meta = useQuery(metaQuery);
  const currency = findCountry(meta.data?.countries ?? [], capabilities.countryCode)?.currencyCode;
  const [draft, setDraft] = useState<GroupFilterDraft>(EMPTY_GROUP_FILTERS);
  const [params, setParams] = useState<GroupSearchParams>({});
  const curriculum = useQuery({ queryKey: dk.curriculum, queryFn: fetchCurriculum, gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });
  const results = useInfiniteQuery({
    queryKey: gk.search(params),
    queryFn: ({ pageParam }) => searchGroupClasses(params, pageParam, Math.min(capabilities.maxPageSize ?? PAGE, PAGE)),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    ...GROUP_COUNTED_READ,
  });
  const cards = results.data?.pages.flatMap((page) => page.items ?? []) ?? [];
  const models = useCardModels(cards);
  const off = results.isError && hasProblemCode(results.error, "tutoring.group_classes_disabled");
  const filtered = Object.keys(params).length > 0;

  const subjects = (curriculum.data?.subjects ?? []).flatMap((s) => (s.id ? [{ id: s.id, name: localName(s.name, locale) || s.code || s.id }] : [])).slice(0, CHIP_LIMIT);
  const subjectName = subjects.find((s) => s.id === draft.subjectId)?.name;

  const { headingRef, settled, ask } = useResultsAnnouncement(results.isFetching && !results.isFetchingNextPage);

  const search = (next: GroupSearchParams, nextDraft: GroupFilterDraft, focus = false) => {
    ask({ focus });
    setDraft(nextDraft);
    // The same search again asks again only when the last try failed: searches are counted.
    if (JSON.stringify(next) === JSON.stringify(params)) {
      if (results.isError) void results.refetch();
    } else setParams(next);
  };
  const apply = (patch: Partial<GroupFilterDraft>) => {
    const next = { ...draft, ...patch };
    // A chip or a subject shortcut is a button of its own: focus goes to the results, as the chip may be gone.
    search(toGroupParams(next, currency), next, true);
  };

  const ta = useTranslations("tutorDirectory.age");
  const chips: FilterChip[] = [
    ...(draft.subjectId && subjectName ? [{ key: "subject", label: subjectName, onRemove: () => apply({ subjectId: "", levelId: "" }) }] : []),
    ...(draft.tutorId ? [{ key: "tutor", label: t("tutorChip", { name: draft.tutorName }), onRemove: () => apply({ tutorId: "", tutorName: "" }) }] : []),
    ...(draft.ageGroup ? [{ key: "age", label: ta(draft.ageGroup), onRemove: () => apply({ ageGroup: "" }) }] : []),
    ...(draft.seatsAvailable ? [{ key: "seats", label: t("filters.seatsAvailable"), onRemove: () => apply({ seatsAvailable: false }) }] : []),
  ];

  return (
    <div className="flex flex-col gap-6" data-testid="group-classes">
      <PageHeader icon={UsersIcon} title={t("title")} description={t("subtitle")} />
      <div className="grid items-start gap-6 lg:grid-cols-[18rem_minmax(0,1fr)]">
        <GroupFilters draft={draft} onDraft={setDraft} currency={currency} onSearch={search} />
        <section aria-label={t("results")} className="flex min-w-0 flex-col gap-4">
          <div className="flex gap-2 overflow-x-auto pb-1" role="group" aria-label={t("subjects")} data-testid="group-subject-chips">
            <Chip on={draft.subjectId === ""} onClick={() => apply({ subjectId: "", levelId: "" })}>
              {t("all")}
            </Chip>
            {subjects.map((subject) => (
              <Chip key={subject.id} on={draft.subjectId === subject.id} onClick={() => apply({ subjectId: subject.id, levelId: "" })}>
                {subject.name}
              </Chip>
            ))}
          </div>
          {filtered ? <ActiveFilterChips chips={chips} testId="group-active-filters" /> : null}
          <h2 ref={headingRef} tabIndex={-1} className="text-heading outline-none">
            {t("resultsHeading")}
          </h2>
          <p role="status" className="sr-only" data-testid="group-results-status">
            {settled && cards.length > 0 ? t("resultsShown", { count: cards.length }) : ""}
          </p>
          {results.isPending && !results.isError ? <LoadingRows rows={3} /> : null}
          {off ? <EmptyNotice icon={UsersIcon}>{t("disabled")}</EmptyNotice> : null}
          {results.isError && !off ? <ErrorNotice message={problemText(results.error, t("searchFailed"))} onRetry={() => void results.refetch()} /> : null}
          {results.data && cards.length === 0 ? (
            <EmptyNotice
              icon={SearchIcon}
              action={
                filtered ? (
                  <Button type="button" variant="outline" onClick={() => search({}, EMPTY_GROUP_FILTERS)}>
                    {tf("reset")}
                  </Button>
                ) : undefined
              }
            >
              {filtered ? t("emptyFiltered") : t("empty")}
            </EmptyNotice>
          ) : null}
          {models.length > 0 ? (
            <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3" data-testid="group-class-list">
              {models.map((model) => (
                <li key={model.id}>
                  <Card model={model} onlyTutor={(tutor) => apply({ tutorId: tutor.id, tutorName: tutor.name })} />
                </li>
              ))}
            </ul>
          ) : null}
          <LoadMore hasMore={results.hasNextPage} loading={results.isFetchingNextPage} onClick={() => void results.fetchNextPage()} />
        </section>
      </div>
    </div>
  );
}

function Chip({ on, onClick, children }: { on: boolean; onClick: () => void; children: React.ReactNode }) {
  return (
    <button
      type="button"
      aria-pressed={on}
      onClick={onClick}
      className={cn(
        "inline-flex min-h-11 items-center justify-center gap-2 shrink-0 rounded-md border-[1.5px] px-4 text-sm font-semibold transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none",
        on ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed",
      )}
    >
      <ChipCheck selected={on} />
      {children}
    </button>
  );
}

/**
 * The API's cards as the card component reads them: the price of the soonest time (copied onto it), who the class is for, and the
 * next weekly times as "Tue 16:00" in the viewer's zone (never the class's, never the browser's once the place is known).
 */
export function useCardModels(cards: readonly GroupClassCard[]): GroupClassCardModel[] {
  const when = useWhen();
  const ages = useAgesText();
  const locale = useLocale();
  const weekday = new Intl.DateTimeFormat(locale, { weekday: "short", timeZone: when.zone });
  return cards.flatMap((card) => {
    if (!card.id) return [];
    const times = soonestFirst(card.weeklyTimes);
    const first = times[0];
    const price = first?.pricePerSessionMinor ?? card.pricePerSessionMinor;
    return [
      {
        id: card.id,
        title: card.title ?? "",
        imageMediaId: card.imageMediaId,
        pricePerSession: price !== undefined && (first?.currencyCode ?? card.currencyCode) ? { priceMinor: price, currencyCode: first?.currencyCode ?? card.currencyCode } : undefined,
        sessionMinutes: card.sessionMinutes,
        levels: ages(card.ageGroups),
        subject: card.subjectName,
        tutor: { id: card.tutor?.id, name: card.tutor?.displayName ?? "", photoMediaId: card.tutor?.photoMediaId, verified: card.tutor?.verified === true },
        home: card.deliveryMode === "HOME",
        areaName: card.area ? localName(card.area.name, locale) : undefined,
        nextTimes: times
          .filter((time) => time.firstSessionAt)
          .slice(0, 3)
          .map((time) => ({ label: `${weekday.format(new Date(time.firstSessionAt ?? ""))} ${when.clock(time.firstSessionAt ?? "")}`, sectionId: time.id, full: isFullTime(time) })),
      } satisfies GroupClassCardModel,
    ];
  });
}
