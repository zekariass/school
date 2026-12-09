"use client";

import { useQueries } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ErrorNotice } from "@/components/console/states";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { childShortName } from "@/lib/family/names";
import type { MyChild } from "@/lib/family/queries";
import { collectionPath } from "@/lib/portfolio/paths";
import { fetchCapabilities, fetchStudentCollections, PORTFOLIO_GC_MS, pfk } from "@/lib/portfolio/queries";
import { CollectionList } from "./collection-list";

/**
 * The collections of the guardian's children that their teachers approved. It appears only for the schools whose
 * capabilities say the full portfolio is on (a school without it, or without portfolios, shows nothing); each list is
 * exactly what the API gives this guardian.
 */
export function FamilyCollections({ childrenShown }: { childrenShown: readonly MyChild[] }) {
  const t = useTranslations("family.portfolio");
  const schoolIds = [...new Set(childrenShown.flatMap((child) => child.schools.map((s) => s.schoolId)))];
  const capabilities = useQueries({
    queries: schoolIds.map((schoolId) => ({
      queryKey: pfk.capabilities(schoolId),
      queryFn: () => fetchCapabilities(schoolId),
      staleTime: 60_000,
      gcTime: PORTFOLIO_GC_MS,
      retry: false,
    })),
  });
  const full = new Set(schoolIds.filter((_, index) => capabilities[index]?.data?.fullEnabled));
  // A refusal (the school has no portfolios, or the link no longer reaches it) shows nothing; anything else can be tried again.
  const broken = capabilities.find((q) => q.isError && !(q.error instanceof ApiRequestError && (q.error.status === 403 || q.error.status === 404)));
  const lists = childrenShown.flatMap((child) => child.schools.filter((s) => full.has(s.schoolId)).map((school) => ({ child, school })));

  if (lists.length === 0) return broken ? <ErrorNotice message={errorMessage(broken.error, t("collectionsFailed"))} onRetry={() => void broken.refetch()} /> : null;
  return (
    <section aria-labelledby="family-portfolio-collections" className="flex flex-col gap-3" data-testid="portfolio-family-collections">
      <h2 id="family-portfolio-collections" className="text-xl font-bold">
        {t("collectionsTitle")}
      </h2>
      <p className="text-sm text-muted-foreground">{t("collectionsSubtitle")}</p>
      {lists.map(({ child, school }) => (
        <div key={`${child.studentId}-${school.schoolId}`} className="flex flex-col gap-2">
          {lists.length > 1 ? (
            <h3 className="font-bold">
              {childShortName(child, childrenShown)} · {school.schoolName}
            </h3>
          ) : null}
          <CollectionList
            queryKey={pfk.collections(school.schoolId, child.studentId)}
            fetchPage={(cursor) => fetchStudentCollections(school.schoolId, child.studentId, cursor)}
            collectionHref={(collection) => collectionPath(school.schoolId, collection.id)}
            emptyText={t("collectionsEmpty")}
            failedText={t("collectionsFailed")}
          />
        </div>
      ))}
    </section>
  );
}
