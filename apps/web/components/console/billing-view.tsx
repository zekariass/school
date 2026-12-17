"use client";

import { useTranslations } from "next-intl";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Link } from "@/i18n/navigation";
import { P } from "@/lib/console/permissions";
import { InvoicesTab } from "./billing-invoices";
import { PricesTab } from "./billing-prices";
import { SchoolDiscountsTab } from "./billing-school-discounts";
import { SchoolPricesTab } from "./billing-school-prices";
import { ListingSettingsTab } from "./billing-settings";
import { useCan } from "./console-context";
import { SECTION_ICONS } from "./section-icons";

/**
 * `/platform/billing`: the tutor listing's plan and its prices per country, the numeric settings of the listing and the directory,
 * the school plans' prices by size and the per-school discounts (M31), and the platform's invoices. Everything a tutor pays or is limited by is set here, in the database, by a platform
 * administrator; nothing on the screens is a constant. The API checks every call again.
 */
export function BillingView() {
  const t = useTranslations("console.billing");
  const ts = useTranslations("console.schoolBilling");
  const canBilling = useCan(P.billingManage);
  const canAudit = useCan(P.auditRead);
  const canSettings = useCan(P.settingsManage);
  if (!canBilling) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.billing} title={t("title")} description={t("subtitle")} />
      <Tabs defaultValue="prices">
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-full justify-start gap-1 overflow-x-auto sm:w-fit">
          <TabsTrigger value="prices" className="min-h-11 shrink-0 px-4">
            {t("tabs.prices")}
          </TabsTrigger>
          <TabsTrigger value="school-prices" className="min-h-11 shrink-0 px-4">
            {ts("tabs.prices")}
          </TabsTrigger>
          <TabsTrigger value="school-discounts" className="min-h-11 shrink-0 px-4">
            {ts("tabs.discounts")}
          </TabsTrigger>
          {canSettings ? (
            <TabsTrigger value="settings" className="min-h-11 shrink-0 px-4">
              {t("tabs.settings")}
            </TabsTrigger>
          ) : null}
          <TabsTrigger value="invoices" className="min-h-11 shrink-0 px-4">
            {t("tabs.invoices")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="prices" className="mt-4 flex flex-col gap-4">
          <PricesTab />
          {canAudit ? (
            <Link href="/platform/audit-log?action=billing." className="inline-flex min-h-11 w-fit items-center gap-2 text-sm font-semibold text-primary underline-offset-4 hover:underline">
              {t("prices.auditLink")}
            </Link>
          ) : null}
        </TabsContent>
        <TabsContent value="school-prices" className="mt-4">
          <SchoolPricesTab />
        </TabsContent>
        <TabsContent value="school-discounts" className="mt-4">
          <SchoolDiscountsTab />
        </TabsContent>
        {canSettings ? (
          <TabsContent value="settings" className="mt-4">
            <ListingSettingsTab />
          </TabsContent>
        ) : null}
        <TabsContent value="invoices" className="mt-4">
          <InvoicesTab />
        </TabsContent>
      </Tabs>
    </div>
  );
}
