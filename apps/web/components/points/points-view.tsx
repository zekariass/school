"use client";

import { AwardIcon, BarChart3Icon, MedalIcon, StarIcon, TrophyIcon } from "lucide-react";
import dynamic from "next/dynamic";
import { useTranslations } from "next-intl";
import { LoadingRows } from "@/components/console/states";
import { PageHeader } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { pointsPageAccess } from "@/lib/points/access";
import { BadgesManager } from "./badges-manager";
import { PointsReport } from "./report-view";
import { SkillsPanel } from "./skills-manager";
import { pageContainerClass } from "@/components/school/page-header";

/** The certificate editor is only for badge managers and only when its tab is opened: it is loaded then, not with the page. */
const CertificatesTab = dynamic(() => import("@/components/certificates/certificates-tab").then((m) => m.CertificatesTab), {
  loading: () => <LoadingRows rows={3} />,
});

/**
 * Points and badges of the school: the report (teachers for their classes, points readers for everything) and,
 * for `school.points.manage`, the school's skills and badges. The API checks every call; this only hides tabs.
 */
export function PointsView() {
  const t = useTranslations("school.points");
  const { permissions, isTeacher } = useSchool();
  const access = pointsPageAccess(permissions, isTeacher);
  if (!access.canSeeReport && !access.canManage) {
    return <RequirePermission anyOf={[]}>{null}</RequirePermission>;
  }
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={TrophyIcon} title={t("page.title")} description={t("page.subtitle")} />
      <Tabs defaultValue={access.canSeeReport ? "report" : "skills"}>
        <TabsList className="max-w-full justify-start overflow-x-auto group-data-[orientation=horizontal]/tabs:h-12">
          {access.canSeeReport ? (
            <TabsTrigger value="report" className="min-h-10 min-w-fit gap-2 px-4" data-testid="tab-report">
              <BarChart3Icon aria-hidden className="size-4" />
              {t("page.tabs.report")}
            </TabsTrigger>
          ) : null}
          {access.canManage ? (
            <TabsTrigger value="skills" className="min-h-10 min-w-fit gap-2 px-4" data-testid="tab-skills">
              <StarIcon aria-hidden className="size-4" />
              {t("page.tabs.skills")}
            </TabsTrigger>
          ) : null}
          {access.canManage ? (
            <TabsTrigger value="badges" className="min-h-10 min-w-fit gap-2 px-4" data-testid="tab-badges">
              <MedalIcon aria-hidden className="size-4" />
              {t("page.tabs.badges")}
            </TabsTrigger>
          ) : null}
          {access.canManage ? (
            <TabsTrigger value="certificates" className="min-h-10 flex-none gap-2 px-4" data-testid="tab-certificates">
              <AwardIcon aria-hidden className="size-4" />
              {t("page.tabs.certificates")}
            </TabsTrigger>
          ) : null}
        </TabsList>
        {access.canSeeReport ? (
          <TabsContent value="report" className="pt-4">
            <PointsReport />
          </TabsContent>
        ) : null}
        {access.canManage ? (
          <TabsContent value="skills" className="pt-4">
            <SkillsPanel scope={{ kind: "school" }} />
          </TabsContent>
        ) : null}
        {access.canManage ? (
          <TabsContent value="badges" className="pt-4">
            <BadgesManager />
          </TabsContent>
        ) : null}
        {access.canManage ? (
          <TabsContent value="certificates" className="pt-4">
            <CertificatesTab />
          </TabsContent>
        ) : null}
      </Tabs>
    </div>
  );
}
