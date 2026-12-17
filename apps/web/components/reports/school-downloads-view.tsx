"use client";

import { FileDownIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { SP } from "@/lib/school/access";
import { DownloadsPanel } from "./downloads-panel";

/**
 * `/s/{slug}/downloads` (U-34): the reports of this school that are prepared in the background, for the people who hold a report
 * permission. What each person may ask for is the API's list for them; the page shows only their own jobs.
 */
export function SchoolDownloadsView() {
  const t = useTranslations("reports");
  const { school } = useSchool();
  return (
    <RequirePermission anyOf={[SP.feesReport, SP.attendanceManage, SP.attendanceRead]}>
      <div className={pageContainerClass("narrow")}>
        <PageHeader icon={FileDownIcon} title={t("title")} description={t("subtitle")} />
        <DownloadsPanel scope={{ kind: "school", schoolId: school.id }} />
      </div>
    </RequirePermission>
  );
}
