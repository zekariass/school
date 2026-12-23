"use client";

import { useQuery } from "@tanstack/react-query";
import { ChartNoAxesColumnIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useSearchParams } from "next/navigation";
import { useMemo, useState } from "react";
import { RangeBar } from "@/components/analytics/range-bar";
import { SummaryTiles } from "@/components/analytics/summary-tiles";
import { ReleaseGateTables } from "@/components/analytics/report-tables";
import { useDisplayPlace } from "@/components/display-context";
import { ProblemNotice } from "@/components/console/problem-notice";
import { LoadingRows } from "@/components/console/states";
import { usePathname, useRouter } from "@/i18n/navigation";
import { ANALYTICS_GC_MS, analyticsKeys, fetchSchoolSummary } from "@/lib/analytics/queries";
import { filtersToQuery, parseFilters, type RangeFilters } from "@/lib/analytics/weeks";
import { localDateIn } from "@/lib/attendance/dates";
import { SP } from "@/lib/school/access";
import { PageHeader, pageContainerClass } from "./page-header";
import { RequirePermission } from "./require-permission";
import { useSchool } from "./school-context";

/** "Your numbers" (under Settings): the school's own weekly figures, the same tables as the platform's release gates. */
export function SchoolNumbersView() {
  const search = useSearchParams();
  const pathname = usePathname();
  const router = useRouter();
  const { school } = useSchool();
  const zone = useDisplayPlace()?.timeZone ?? school.timezone;
  // Only the week range is read from the address here (a school filter has no meaning on this page).
  const { from, to } = useMemo(() => parseFilters(search), [search]);
  const [today] = useState(() => localDateIn(zone, new Date()));

  function apply(range: { from: string; to: string } | null) {
    const query = range ? filtersToQuery(range) : "";
    router.replace(query ? `${pathname}?${query}` : pathname);
  }

  return (
    <RequirePermission anyOf={[SP.settings]}>
      <SchoolNumbersScreen schoolId={school.id} range={{ from, to }} today={today} onApply={apply} />
    </RequirePermission>
  );
}

/** The screen without the address wiring (the tests render this). */
export function SchoolNumbersScreen({
  schoolId,
  range,
  today,
  onApply,
}: {
  schoolId: string;
  range: RangeFilters;
  today: string;
  onApply: (range: { from: string; to: string } | null) => void;
}) {
  const t = useTranslations("school.numbers");
  const summary = useQuery({
    queryKey: analyticsKeys.school(schoolId, range),
    queryFn: () => fetchSchoolSummary(schoolId, range),
    gcTime: ANALYTICS_GC_MS,
  });

  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={ChartNoAxesColumnIcon} title={t("title")} description={t("subtitle")} />
      <p className="-mt-3 text-sm text-muted-foreground">{t("noPeople")}</p>
      <RangeBar key={filtersToQuery(range)} today={today} from={range.from} to={range.to} onApply={onApply} />
      {summary.isPending ? <LoadingRows rows={5} /> : null}
      {summary.isError ? <ProblemNotice error={summary.error} fallback={t("loadFailed")} /> : null}
      {summary.data ? (
        <div className="flex flex-col gap-3">
          <SummaryTiles report={summary.data} />
          <ReleaseGateTables report={summary.data} showSchools={false} />
          <p className="text-sm text-muted-foreground">{t("notes")}</p>
        </div>
      ) : null}
    </div>
  );
}
