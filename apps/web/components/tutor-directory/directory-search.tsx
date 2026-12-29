"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { SearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { findCountry } from "@school/validation/country";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { InquiriesLink } from "@/components/tutor-inquiries/entry-card";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useResultsAnnouncement } from "@/components/tutoring/use-results-announcement";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { metaQuery } from "@/lib/meta-query";
import { clearsArea, draftWithout, paramsWithout, type ChipId } from "@/lib/tutor-directory/chips";
import { COUNTED_READ, dk, searchTutors } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities } from "@/lib/tutor-directory/types";
import type { SearchParams } from "@/lib/tutor-directory/view";
import { OrderingNote } from "./ordering-note";
import { SearchChips } from "./search-chips";
import { SearchFilters } from "./search-filters";
import { TutorRows } from "./tutor-card";
import { useDirectoryFilters } from "./use-filters";

/** "Find a tutor": a soft hero, then the filters on the left, the verified, listed tutors the API lets this person see on the right. */
export function DirectorySearch() {
  return <TutoringArea>{(capabilities) => <SearchArea capabilities={capabilities} />}</TutoringArea>;
}

function SearchArea({ capabilities }: { capabilities: DirectoryCapabilities }) {
  const t = useTranslations("tutorDirectory");
  const problemText = useProblemText();
  const meta = useQuery(metaQuery);
  // The currency of the visitor's directory country, from the API (D42).
  const currency = findCountry(meta.data?.countries ?? [], capabilities.countryCode)?.currencyCode;
  const filters = useDirectoryFilters();
  const [params, setParams] = useState<SearchParams>({});
  // The name of the place the last search was sent with (its chip), as it was chosen then.
  const [areaName, setAreaName] = useState("");
  const results = useInfiniteQuery({
    queryKey: dk.search(params),
    queryFn: ({ pageParam }) => searchTutors(params, pageParam, capabilities.maxPageSize),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    ...COUNTED_READ,
  });
  const pages = results.data?.pages ?? [];
  const cards = pages.flatMap((page) => page.items ?? []);
  const { headingRef, settled, ask } = useResultsAnnouncement(results.isFetching && !results.isFetchingNextPage);

  const run = (next: SearchParams, area: string, focus: boolean) => {
    ask({ focus });
    setAreaName(area);
    // The same search again asks again only when the last try failed: searches are counted.
    if (JSON.stringify(next) === JSON.stringify(params)) {
      if (results.isError) void results.refetch();
    } else setParams(next);
  };
  // A chip is a button: removing it is a search the person asked for, the same one without that filter.
  const removeChip = (id: ChipId) => {
    filters.setDraft(draftWithout(filters.draft, id));
    if (clearsArea(id)) filters.setAreaPath([]);
    run(paramsWithout(params, id), clearsArea(id) ? "" : areaName, true);
  };

  const root = useRef<HTMLDivElement>(null);
  // The words field when it is on screen, else (on a phone the filters are folded) the list of results.
  const find = () => {
    const field = root.current?.querySelector<HTMLInputElement>('input[type="search"]');
    if (field && field.offsetParent !== null) field.focus();
    else headingRef.current?.focus();
  };

  return (
    <div ref={root} className="flex flex-col gap-6" data-testid="directory-search">
      <div className="flex justify-end empty:hidden">
        <InquiriesLink />
      </div>
      <header className="flex flex-col items-center gap-3 rounded-2xl bg-linear-to-b from-primary-soft to-background px-4 py-10 text-center sm:py-14" data-testid="directory-hero">
        <h1 className="max-w-2xl font-heading text-title1 leading-tight break-words">{t("hero.title")}</h1>
        <p className="max-w-xl text-muted-foreground">{t("subtitle")}</p>
        <Button type="button" size="lg" className="min-h-12 rounded-full px-8" onClick={find}>
          <SearchIcon aria-hidden />
          {t("title")}
        </Button>
      </header>
      <div className="grid items-start gap-6 lg:grid-cols-[18rem_minmax(0,1fr)]">
        <SearchFilters currency={currency} durations={capabilities.lessonDurations} filters={filters} onSearch={(next) => run(next, filters.areaPath.at(-1)?.label ?? "", false)} />
        <div className="flex min-w-0 flex-col gap-4">
          <OrderingNote ordering={pages[0]?.ordering ?? capabilities.ordering} />
          <section aria-label={t("results")} className="flex flex-col gap-3">
            <SearchChips params={params} areaName={areaName} onRemove={removeChip} />
            <h2 ref={headingRef} tabIndex={-1} className="text-heading outline-none">
              {t("resultsHeading")}
            </h2>
            <p role="status" className="sr-only" data-testid="directory-results-status">
              {settled && cards.length > 0 ? t("resultsShown", { count: cards.length }) : ""}
            </p>
            {results.isPending && !results.isError ? <LoadingRows rows={4} /> : null}
            {results.isError ? <ErrorNotice message={problemText(results.error, t("searchFailed"))} onRetry={() => void results.refetch()} /> : null}
            {results.data && cards.length === 0 ? <EmptyNotice icon={SearchIcon}>{t("empty")}</EmptyNotice> : null}
            {cards.length > 0 ? <TutorRows cards={cards} headingLevel="h3" /> : null}
            <LoadMore hasMore={results.hasNextPage} loading={results.isFetchingNextPage} onClick={() => void results.fetchNextPage()} />
          </section>
        </div>
      </div>
    </div>
  );
}
