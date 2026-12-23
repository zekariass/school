"use client";

import { useQuery } from "@tanstack/react-query";
import { ReceiptTextIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { Link, usePathname } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { activeFeesTab, canManageFees, canReadFees, canSeeFeeReports, FEES_TAB_PATH, feesTabs } from "@/lib/fees/access";
import { FEES_GC_MS, fetchCreditPending, fk } from "@/lib/fees/queries";
import { fetchOverview, SETTLEMENT_GC_MS, sp } from "@/lib/settlements/queries";
import { SP } from "@/lib/school/access";
import { cn } from "@/lib/utils";
import { useFeesAvailable } from "./fees-ui";
import { ReportsView } from "./reports-view";

/**
 * The frame of every fee page of a school: the header, the row of sections and the "not switched on" notice. Holders of
 * `school.fees.read` look the feature up with one cheap read (the API answers 403 `fee.feature_disabled` while it is off);
 * the sections open only when the school has it. The roles section alone needs only the staff permission, which the API
 * answers for itself.
 */
export function FeesShell({ children }: { children: React.ReactNode }) {
  const t = useTranslations("school.fees");
  const { school, permissions } = useSchool();
  const pathname = usePathname();
  const reads = canReadFees(permissions);
  const reportsOnly = !reads && canSeeFeeReports(permissions);
  const looks = reads || reportsOnly;
  const available = useFeesAvailable();
  // D46: the payouts tab exists only once the API said school payouts are on for this school's country
  const payouts = useQuery({
    queryKey: sp.overview(school.id),
    queryFn: () => fetchOverview(school.id),
    enabled: canManageFees(permissions) && available.data === true,
    staleTime: 60_000,
    gcTime: SETTLEMENT_GC_MS,
    retry: false,
  });
  const tabs = feesTabs(permissions, { payoutsOn: payouts.data?.enabled === true });
  const base = `/s/${school.slug}/fees`;
  const requested = activeFeesTab(pathname, base);
  // Somebody with the reports only has no invoice list: the section's front page is the reports for them.
  const frontIsReports = reportsOnly && requested === "invoices";
  const current = frontIsReports ? "reports" : requested;
  const pending = useQuery({
    queryKey: fk.creditPending(school.id),
    queryFn: () => fetchCreditPending(school.id),
    enabled: reads && available.data === true,
    gcTime: FEES_GC_MS,
  });
  const waiting = pending.data ? pending.data.applications + pending.data.returns : 0;

  return (
    <RequirePermission anyOf={[SP.feesRead, SP.feesReport, SP.staff]}>
      <div className={pageContainerClass("wide")}>
        <PageHeader icon={ReceiptTextIcon} title={t("title")} description={t("subtitle")} />
        {looks && available.isPending ? (
          <LoadingRows rows={3} />
        ) : looks && available.isError ? (
          <ErrorNotice message={errorMessage(available.error, t("loadFailed"))} onRetry={() => void available.refetch()} />
        ) : looks && available.data === false ? (
          <EmptyNotice icon={ReceiptTextIcon}>{t("notEnabled")}</EmptyNotice>
        ) : (
          <>
            <nav aria-label={t("tabsLabel")} className="-mx-1 overflow-x-auto px-1">
              <ul className="flex flex-nowrap gap-1">
                {tabs.map((id) => {
                  const slug = FEES_TAB_PATH[id];
                  const active = id === current;
                  return (
                    <li key={id} className="shrink-0">
                      <Link
                        href={slug ? `${base}/${slug}` : base}
                        aria-current={active ? "page" : undefined}
                        className={cn(
                          "flex min-h-11 items-center rounded-md px-4 text-[0.95rem] transition-colors",
                          active ? "bg-primary-soft font-semibold text-brand" : "font-medium text-muted-foreground hover:bg-raised hover:text-foreground",
                        )}
                      >
                        {t(`tabs.${id}`)}
                        {id === "credit" && waiting > 0 ? (
                          <span className="ms-2 rounded-full bg-muted px-2 text-xs tabular-nums text-foreground">
                            <span aria-hidden>{waiting}</span>
                            <span className="sr-only">{t("creditWaiting", { count: waiting })}</span>
                          </span>
                        ) : null}
                      </Link>
                    </li>
                  );
                })}
              </ul>
            </nav>
            {frontIsReports ? <ReportsView /> : children}
          </>
        )}
      </div>
    </RequirePermission>
  );
}
