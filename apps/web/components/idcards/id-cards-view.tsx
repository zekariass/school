"use client";

import { IdCardIcon, ListChecksIcon, PrinterIcon, SwatchBookIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { errorMessage } from "@/lib/console/errors";
import { isFeatureOff } from "@/lib/idcards/problems";
import { SP } from "@/lib/school/access";
import { BatchPanel } from "./batch-panel";
import { CardsList } from "./cards-list";
import { TemplatesPanel } from "./templates-panel";
import { useTemplates } from "./use-idcards";

type Tab = "cards" | "batch" | "templates";

const TAB_CLASS =
  "h-12 min-h-11 flex-none gap-2 rounded-none px-3.5 text-sm font-semibold data-[state=active]:text-primary md:text-base group-data-[variant=line]/tabs-list:after:bottom-0 group-data-[variant=line]/tabs-list:after:h-[3px] group-data-[variant=line]/tabs-list:after:rounded-full group-data-[variant=line]/tabs-list:after:bg-primary";

/** What the pages show while the school has not switched ID cards and student numbers on (403 `idcard.feature_disabled`). */
export function FeatureOffNotice() {
  const t = useTranslations("school.idcards");
  return (
    <div data-testid="idcards-off">
      <EmptyNotice icon={IdCardIcon}>{t("featureOff")}</EmptyNotice>
    </div>
  );
}

/**
 * ID cards of a school: every card with its state, the batch print of a class, and the card templates. For holders of
 * `school.idcards.manage`; a school without the feature gets a plain "not switched on". Student names, numbers and photos
 * stay in memory (short `gcTime`), never in the address bar or the page title.
 */
export function IdCardsView() {
  return (
    <RequirePermission anyOf={[SP.idcardsManage]}>
      <IdCardsBody />
    </RequirePermission>
  );
}

function IdCardsBody() {
  const t = useTranslations("school.idcards");
  const [tab, setTab] = useState<Tab>("cards");
  // One cheap call tells whether the feature is on (the templates are needed by two of the tabs anyway).
  const probe = useTemplates();

  if (probe.isPending) return <LoadingRows rows={3} />;
  if (probe.isError) return isFeatureOff(probe.error) ? <FeatureOffNotice /> : <ErrorNotice message={errorMessage(probe.error, t("loadFailed"))} onRetry={() => void probe.refetch()} />;

  return (
    <div className={pageContainerClass("wide")} data-testid="idcards-page">
      <PageHeader icon={IdCardIcon} title={t("title")} description={t("subtitle")} />
      <Tabs value={tab} onValueChange={(value) => setTab(value === "batch" ? "batch" : value === "templates" ? "templates" : "cards")}>
        <TabsList variant="line" className="h-auto w-full justify-start overflow-x-auto" aria-label={t("tabs.label")}>
          <TabsTrigger value="cards" className={TAB_CLASS} data-testid="idcards-tab-cards">
            <ListChecksIcon aria-hidden />
            {t("tabs.cards")}
          </TabsTrigger>
          <TabsTrigger value="batch" className={TAB_CLASS} data-testid="idcards-tab-batch">
            <PrinterIcon aria-hidden />
            {t("tabs.batch")}
          </TabsTrigger>
          <TabsTrigger value="templates" className={TAB_CLASS} data-testid="idcards-tab-templates">
            <SwatchBookIcon aria-hidden />
            {t("tabs.templates")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="cards" className="pt-4">
          <CardsList />
        </TabsContent>
        <TabsContent value="batch" className="pt-4">
          <BatchPanel />
        </TabsContent>
        <TabsContent value="templates" className="pt-4">
          <TemplatesPanel />
        </TabsContent>
      </Tabs>
    </div>
  );
}
