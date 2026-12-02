"use client";

import { GraduationCapIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { errorMessage } from "@/lib/console/errors";
import { isFeatureOff } from "@/lib/grading/view";
import { RubricsView } from "./rubrics-view";
import { SchemesView } from "./schemes-view";
import { useGradingCapabilities } from "./use-grading";

/**
 * The school's grading setup: schemes (scales and bands, from a country template or from scratch) and rubrics. Only for holders
 * of `school.grading.manage` and only where the school has grading on; the API checks every call again.
 */
export function GradingAdminView() {
  return (
    <RequirePermission anyOf={["school.grading.manage"]}>
      <Content />
    </RequirePermission>
  );
}

function Content() {
  const t = useTranslations("school.grading.admin");
  const { school } = useSchool();
  const caps = useGradingCapabilities(school.id);
  const [tab, setTab] = useState("schemes");
  return (
    <div className={pageContainerClass("wide")} data-testid="grading-admin">
      <PageHeader icon={GraduationCapIcon} title={t("title")} description={t("subtitle")} />
      {caps.isPending ? (
        <LoadingRows rows={3} />
      ) : caps.isError ? (
        isFeatureOff(caps.error) ? (
          <EmptyNotice icon={GraduationCapIcon}>{t("off")}</EmptyNotice>
        ) : (
          <ErrorNotice message={errorMessage(caps.error, t("loadFailed"))} onRetry={() => void caps.refetch()} />
        )
      ) : !caps.data.enabled ? (
        <EmptyNotice icon={GraduationCapIcon}>{t("off")}</EmptyNotice>
      ) : (
        <Tabs value={tab} onValueChange={setTab} className="gap-0">
          <TabsList variant="line" aria-label={t("tabs.label")} className="w-full justify-start gap-0 overflow-x-auto rounded-none border-b p-0 group-data-[orientation=horizontal]/tabs:h-12">
            {(["schemes", "rubrics"] as const).map((id) => (
              <TabsTrigger
                key={id}
                value={id}
                data-testid={`grading-tab-${id}`}
                className="h-12 min-h-11 flex-none rounded-none px-3.5 text-sm font-semibold data-[state=active]:text-primary md:text-base group-data-[variant=line]/tabs-list:after:bottom-0 group-data-[variant=line]/tabs-list:after:h-[3px] group-data-[variant=line]/tabs-list:after:rounded-full group-data-[variant=line]/tabs-list:after:bg-primary"
              >
                {t(`tabs.${id}`)}
              </TabsTrigger>
            ))}
          </TabsList>
          <TabsContent value="schemes" className="pt-4">
            <SchemesView />
          </TabsContent>
          <TabsContent value="rubrics" className="pt-4">
            <RubricsView />
          </TabsContent>
        </Tabs>
      )}
    </div>
  );
}
