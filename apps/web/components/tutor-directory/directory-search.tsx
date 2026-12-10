"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { SearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { findCountry } from "@school/validation/country";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { InquiriesLink } from "@/components/tutor-inquiries/entry-card";
import { PageHeader } from "@/components/school/page-header";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { LoadAllSaved } from "@/components/tutoring/use-saved";
import { useProblemText } from "@/components/tutors/shared";
import { metaQuery } from "@/lib/meta-query";
import { COUNTED_READ, dk, searchTutors } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities } from "@/lib/tutor-directory/types";
import type { SearchParams } from "@/lib/tutor-directory/view";
import { OrderingNote } from "./ordering-note";
import { SearchFilters } from "./search-filters";
import { TutorCard } from "./tutor-card";

/** "Find a tutor": the filters on the left, the verified, listed tutors the API lets this person see on the right. */
export function DirectorySearch() {
  return <TutoringArea>{(capabilities) => <SearchArea capabilities={capabilities} />}</TutoringArea>;
}

function SearchArea({ capabilities }: { capabilities: DirectoryCapabilities }) {
  const t = useTranslations("tutorDirectory");
  const problemText = useProblemText();
  const meta = useQuery(metaQuery);
  // The currency of the visitor's directory country, from the API (D42).
  const currency = findCountry(meta.data?.countries ?? [], capabilities.countryCode)?.currencyCode;
  const [params, setParams] = useState<SearchParams>({});
  const results = useInfiniteQuery({
    queryKey: dk.search(params),
    queryFn: ({ pageParam }) => searchTutors(params, pageParam, capabilities.maxPageSize),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    ...COUNTED_READ,
  });
  const pages = results.data?.pages ?? [];
  const cards = pages.flatMap((page) => page.items ?? []);

  return (
    <div className="flex flex-col gap-6" data-testid="directory-search">
      <LoadAllSaved />
      <PageHeader icon={SearchIcon} title={t("title")} description={t("subtitle")} actions={<InquiriesLink />} />
      <div className="grid items-start gap-6 lg:grid-cols-[18rem_minmax(0,1fr)]">
        <SearchFilters
          currency={currency}
          onSearch={(next) => {
            // The same search again asks again only when the last try failed: searches are counted.
            if (JSON.stringify(next) === JSON.stringify(params)) {
              if (results.isError) void results.refetch();
            } else setParams(next);
          }}
        />
        <div className="flex min-w-0 flex-col gap-4">
          <OrderingNote ordering={pages[0]?.ordering ?? capabilities.ordering} />
          <section aria-label={t("results")} className="flex flex-col gap-3">
            <h2 className="text-lg font-semibold">{t("resultsHeading")}</h2>
            {results.isPending && !results.isError ? <LoadingRows rows={4} /> : null}
            {results.isError ? <ErrorNotice message={problemText(results.error, t("searchFailed"))} onRetry={() => void results.refetch()} /> : null}
            {results.data && cards.length === 0 ? <EmptyNotice icon={SearchIcon}>{t("empty")}</EmptyNotice> : null}
            {cards.length > 0 ? (
              <ul className="flex flex-col gap-3">
                {cards.map((card) => (
                  <li key={card.tutorId}>
                    <TutorCard card={card} />
                  </li>
                ))}
              </ul>
            ) : null}
            <LoadMore hasMore={results.hasNextPage} loading={results.isFetchingNextPage} onClick={() => void results.fetchNextPage()} />
          </section>
        </div>
      </div>
    </div>
  );
}
