"use client";

import { useQuery } from "@tanstack/react-query";
import { GaugeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { RangeBar } from "@/components/analytics/range-bar";
import { ReleaseGateTables } from "@/components/analytics/report-tables";
import { useDisplayPlace } from "@/components/display-context";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Label } from "@/components/ui/label";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { usePathname, useRouter } from "@/i18n/navigation";
import { localDateIn } from "@/lib/attendance/dates";
import { ANALYTICS_GC_MS, analyticsKeys, fetchReleaseGates } from "@/lib/analytics/queries";
import { filtersToQuery, parseFilters, type ReleaseGateFilters } from "@/lib/analytics/weeks";
import { fetchSchools, queryKeys } from "@/lib/console/queries";
import { shortId } from "@/lib/short-id";
import { useSearchParams } from "next/navigation";
import { ProblemNotice } from "./problem-notice";
import { LoadingRows } from "./states";

/** Used when the place is unknown (never the browser's zone). */
const FALLBACK_ZONE = "UTC";
/** Radix Select has no empty value: this stands for "all schools". */
const ALL_SCHOOLS = "all";

/** The release-gate figures of spec section 133: weekly tables and rates for the platform or one school (`platform.analytics.read`). */
export function ReleaseGatesView() {
  const search = useSearchParams();
  const pathname = usePathname();
  const router = useRouter();
  const zone = useDisplayPlace()?.timeZone ?? FALLBACK_ZONE;
  const filters = useMemo(() => parseFilters(search), [search]);
  const [today] = useState(() => localDateIn(zone, new Date()));

  function apply(next: ReleaseGateFilters) {
    const query = filtersToQuery(next);
    router.replace(query ? `${pathname}?${query}` : pathname);
  }

  return <ReleaseGatesScreen filters={filters} today={today} onApply={apply} />;
}

/** The screen without the address wiring (the tests render this). */
export function ReleaseGatesScreen({
  filters,
  today,
  onApply,
}: {
  filters: ReleaseGateFilters;
  today: string;
  onApply: (filters: ReleaseGateFilters) => void;
}) {
  const t = useTranslations("console.releaseGates");
  const report = useQuery({
    queryKey: analyticsKeys.platform(filters),
    queryFn: () => fetchReleaseGates(filters),
    gcTime: ANALYTICS_GC_MS,
  });

  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={GaugeIcon} title={t("title")} description={t("subtitle")} />
      <p className="-mt-3 text-sm text-muted-foreground">{t("noPeople")}</p>
      <RangeBar
        // A change of the address (a preset, reset) starts the form over from the new filters.
        key={filtersToQuery(filters)}
        today={today}
        from={filters.from}
        to={filters.to}
        onApply={(range) => onApply({ schoolId: filters.schoolId, ...(range ?? {}) })}
      >
        <SchoolFilter
          schoolId={filters.schoolId}
          onChange={(schoolId) => onApply({ ...(filters.from && filters.to ? { from: filters.from, to: filters.to } : {}), ...(schoolId ? { schoolId } : {}) })}
        />
      </RangeBar>
      {report.isPending ? <LoadingRows rows={5} /> : null}
      {report.isError ? <ProblemNotice error={report.error} fallback={t("loadFailed")} /> : null}
      {report.data ? (
        <div className="flex flex-col gap-3">
          <p className="text-sm text-muted-foreground">{filters.schoolId ? t("scopeSchool") : t("scopePlatform")}</p>
          <ReleaseGateTables report={report.data} showSchools={!filters.schoolId} />
          <p className="text-sm text-muted-foreground">{filters.schoolId ? t("notesSchool") : t("notesPlatform")}</p>
        </div>
      ) : null}
    </div>
  );
}

/** One school or all of them added up. The list is the same picker the settings console uses (the first 100 schools). */
function SchoolFilter({ schoolId, onChange }: { schoolId?: string; onChange: (schoolId: string | undefined) => void }) {
  const t = useTranslations("console.releaseGates");
  const schools = useQuery({
    queryKey: queryKeys.schools({ picker: true }),
    queryFn: () => fetchSchools({}, undefined, 100),
  });
  const items = schools.data?.items ?? [];
  const known = !schoolId || items.some((s) => s.id === schoolId);
  return (
    <div className="flex min-w-64 flex-col gap-1.5">
      <Label htmlFor="release-gates-school">{t("school")}</Label>
      <Select value={schoolId ?? ALL_SCHOOLS} onValueChange={(value) => onChange(value === ALL_SCHOOLS ? undefined : value)}>
        <SelectTrigger id="release-gates-school" className="w-full">
          <SelectValue placeholder={schools.isPending ? t("loadingSchools") : t("allSchools")} />
        </SelectTrigger>
        <SelectContent>
          <SelectItem value={ALL_SCHOOLS}>{t("allSchools")}</SelectItem>
          {!known && schoolId ? <SelectItem value={schoolId}>{shortId(schoolId)}</SelectItem> : null}
          {items.map((s) => (
            <SelectItem key={s.id} value={s.id}>
              {s.name}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    </div>
  );
}
