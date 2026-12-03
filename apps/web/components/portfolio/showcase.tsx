"use client";

import { useTranslations } from "next-intl";
import { fetchClassShowcase, fetchSchoolShowcase, pfk } from "@/lib/portfolio/queries";
import { ItemList } from "./item-list";

/**
 * Featured work (M20): the class showcase or the school showcase, exactly what the API lists. A feature is a mark, never
 * an audience, and the help line says so. Mount it only where the school has the full portfolio (`fullEnabled`).
 */
export function Showcase({ schoolId, classId, itemHref }: { schoolId: string; /** Left out for the school's showcase. */ classId?: string; itemHref: (item: { id: string }) => string }) {
  const t = useTranslations("school.portfolio.showcase");
  const heading = classId ? "portfolio-class-showcase-title" : "portfolio-school-showcase-title";
  return (
    <section aria-labelledby={heading} className="flex flex-col gap-3">
      <h2 id={heading} className="text-xl font-bold">
        {t(classId ? "classTitle" : "schoolTitle")}
      </h2>
      <p className="text-sm text-muted-foreground">{t("help")}</p>
      <ItemList
        queryKey={classId ? pfk.classShowcase(schoolId, classId) : pfk.schoolShowcase(schoolId)}
        fetchPage={(cursor) => (classId ? fetchClassShowcase(schoolId, classId, cursor) : fetchSchoolShowcase(schoolId, cursor))}
        itemHref={itemHref}
        showStudent
        emptyText={t("empty")}
        failedText={t("failed")}
        testId={classId ? "portfolio-class-showcase" : "portfolio-school-showcase"}
      />
    </section>
  );
}
