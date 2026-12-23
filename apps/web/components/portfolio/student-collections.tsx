"use client";

import { PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { useRouter } from "@/i18n/navigation";
import { collectionPath } from "@/lib/portfolio/paths";
import { fetchStudentCollections, pfk } from "@/lib/portfolio/queries";
import { CollectionFormDialog } from "./collection-form";
import { CollectionList } from "./collection-list";
import { Notice } from "@/components/ui/notice";

/**
 * The student's own collections. "New collection" appears when the API says the student may curate
 * (`studentMayCurate`); the list is what the API answers either way. A new one opens on its own page, where it is sent
 * to the teacher.
 */
export function StudentCollections({ schoolId, studentId, mayCurate }: { schoolId: string; studentId: string; mayCurate: boolean }) {
  const t = useTranslations("school.portfolio.collections");
  const router = useRouter();
  const [creating, setCreating] = useState(false);
  return (
    <div className="flex flex-col gap-4" data-testid="portfolio-collections">
      <p className="text-sm text-muted-foreground">{t("studentHelp")}</p>
      {mayCurate ? (
        <Button type="button" className="self-start" onClick={() => setCreating(true)} data-testid="portfolio-collection-new">
          <PlusIcon aria-hidden />
          {t("new")}
        </Button>
      ) : (
        <Notice tone="neutral" role="note">
          {t("createOff")}
        </Notice>
      )}
      <CollectionList
        queryKey={pfk.collections(schoolId, studentId)}
        fetchPage={(cursor) => fetchStudentCollections(schoolId, studentId, cursor)}
        collectionHref={(collection) => collectionPath(schoolId, collection.id)}
        emptyText={t("mineEmpty")}
        failedText={t("failed")}
        testId="portfolio-collection-list"
      />
      {creating ? (
        <CollectionFormDialog
          schoolId={schoolId}
          studentId={studentId}
          onClose={() => setCreating(false)}
          onCreated={(collection) => router.push(collectionPath(schoolId, collection.id))}
        />
      ) : null}
    </div>
  );
}
