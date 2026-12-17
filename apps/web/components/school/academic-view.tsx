"use client";

import { CalendarRangeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { SP } from "@/lib/school/access";
import { GradesTab, SubjectsTab } from "./academic-grades";
import { YearsTab } from "./academic-years";
import { PageHeader } from "./page-header";
import { RolloverTab } from "./rollover-tab";
import { RequirePermission } from "./require-permission";
import { pageContainerClass } from "@/components/school/page-header";

export function AcademicView() {
  const t = useTranslations("school.academic");
  return (
    <RequirePermission anyOf={[SP.academic]}>
      <div className={pageContainerClass("narrow")}>
        <PageHeader icon={CalendarRangeIcon} title={t("title")} description={t("subtitle")} />
        <Tabs defaultValue="years">
          <TabsList className="h-auto flex-wrap">
            <TabsTrigger value="years" className="min-h-10 px-4">
              {t("tabs.years")}
            </TabsTrigger>
            <TabsTrigger value="grades" className="min-h-10 px-4">
              {t("tabs.grades")}
            </TabsTrigger>
            <TabsTrigger value="subjects" className="min-h-10 px-4">
              {t("tabs.subjects")}
            </TabsTrigger>
            <TabsTrigger value="rollover" className="min-h-10 px-4">
              {t("tabs.rollover")}
            </TabsTrigger>
          </TabsList>
          <TabsContent value="years" className="pt-4">
            <YearsTab />
          </TabsContent>
          <TabsContent value="grades" className="pt-4">
            <GradesTab />
          </TabsContent>
          <TabsContent value="subjects" className="pt-4">
            <SubjectsTab />
          </TabsContent>
          <TabsContent value="rollover" className="pt-4">
            <RolloverTab />
          </TabsContent>
        </Tabs>
      </div>
    </RequirePermission>
  );
}
