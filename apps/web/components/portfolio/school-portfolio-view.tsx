"use client";

import { useTranslations } from "next-intl";
import { lazy, Suspense } from "react";
import { LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { workspaceItemPath } from "@/lib/portfolio/paths";
import { fetchSchoolGallery, pfk } from "@/lib/portfolio/queries";
import { ItemList } from "./item-list";
import { usePortfolioCapabilities } from "./use-portfolio";

// The school showcase (M20) is loaded only where the school has the full portfolio.
const Showcase = lazy(() => import("./showcase").then((m) => ({ default: m.Showcase })));

/**
 * The school gallery in the workspace: approved items whose audience is the whole school (empty unless the school allows
 * it), and above it the school showcase where the school has the full portfolio.
 */
export function SchoolPortfolioView() {
  const t = useTranslations("school.portfolio.schoolPage");
  const { school } = useSchool();
  const caps = usePortfolioCapabilities(school.id);
  const href = (item: { id: string }) => workspaceItemPath(school.slug, item.id);
  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-4">
      <header className="flex flex-col gap-1">
        <h1 className="text-3xl font-bold">{t("title")}</h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {caps.data?.fullEnabled ? (
        <>
          <Suspense fallback={<LoadingRows rows={2} />}>
            <Showcase schoolId={school.id} itemHref={href} />
          </Suspense>
          <h2 className="pt-4 text-xl font-bold">{t("galleryTitle")}</h2>
        </>
      ) : null}
      <ItemList
        queryKey={pfk.schoolGallery(school.id)}
        fetchPage={(cursor) => fetchSchoolGallery(school.id, cursor)}
        itemHref={href}
        showStudent
        emptyText={t("empty")}
        failedText={t("failed")}
        testId="portfolio-school-gallery"
      />
    </div>
  );
}
