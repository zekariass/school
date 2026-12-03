"use client";

import { useTranslations } from "next-intl";
import { useSchool } from "@/components/school/school-context";
import { workspaceCollectionPath, workspaceItemPath } from "@/lib/portfolio/paths";
import { fetchCollectionQueue, pfk } from "@/lib/portfolio/queries";
import { CollectionList } from "./collection-list";
import { Showcase } from "./showcase";

/**
 * The full-portfolio parts of a class page (M20): the collections waiting for review (for reviewers; the API answers 403
 * to a teacher who does not review this class, and its sentence is shown) and the class showcase.
 */
export function ClassCollections({ classId, reviewer }: { classId: string; reviewer: boolean }) {
  const t = useTranslations("school.portfolio.classTab");
  const { school } = useSchool();
  return (
    <>
      {reviewer ? (
        <section aria-labelledby="portfolio-collection-queue-title" className="flex flex-col gap-3">
          <h2 id="portfolio-collection-queue-title" className="text-xl font-bold">
            {t("collectionQueue")}
          </h2>
          <p className="text-sm text-muted-foreground">{t("collectionQueueHelp")}</p>
          <CollectionList
            queryKey={pfk.collectionQueue(school.id, classId)}
            fetchPage={(cursor) => fetchCollectionQueue(school.id, classId, cursor)}
            collectionHref={(collection) => workspaceCollectionPath(school.slug, collection.id)}
            showStudent
            emptyText={t("collectionQueueEmpty")}
            failedText={t("collectionQueueFailed")}
            testId="portfolio-collection-queue"
          />
        </section>
      ) : null}
      <Showcase schoolId={school.id} classId={classId} itemHref={(item) => workspaceItemPath(school.slug, item.id)} />
    </>
  );
}
