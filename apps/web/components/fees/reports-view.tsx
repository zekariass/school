"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { FEES_GC_MS, fk } from "@/lib/fees/queries";
import { fetchReportAccess, REPORT_KINDS, type ReportKind } from "@/lib/fees/reports";
import { ArrearsReportView } from "./report-arrears";
import { CashBookView } from "./report-cash-book";
import { CollectionsReportView } from "./report-collections";
import { RegisterReportView } from "./report-register";

/**
 * The fee reports of a school. Who may see them, and whether they cover the whole school or one campus, is the API's answer;
 * which report is open stays in memory.
 */
export function ReportsView() {
  const t = useTranslations("school.fees.reports");
  const { school } = useSchool();
  const [kind, setKind] = useState<ReportKind>("arrears");
  const access = useQuery({
    queryKey: fk.reportAccess(school.id),
    queryFn: () => fetchReportAccess(school.id),
    gcTime: FEES_GC_MS,
    retry: false,
  });

  if (access.isPending) return <LoadingRows rows={3} />;
  if (access.isError) return <ErrorNotice message={errorMessage(access.error, t("loadFailed"))} onRetry={() => void access.refetch()} />;
  const campuses = access.data.campuses.map((campus) => campus.name).join(", ");

  return (
    <div className="flex flex-col gap-4">
      {access.data.scope === "CAMPUS" ? (
        <p role="status" className="rounded-xl bg-accent p-3 text-sm font-medium text-accent-foreground">
          {t("scopeCampus", { campuses })}
        </p>
      ) : null}
      <div role="group" aria-label={t("kindsLabel")} className="flex flex-wrap gap-2">
        {REPORT_KINDS.map((id) => (
          <Button key={id} variant={kind === id ? "default" : "outline"} aria-pressed={kind === id} className="min-h-11" onClick={() => setKind(id)}>
            {t(`kinds.${id}`)}
          </Button>
        ))}
      </div>
      {kind === "arrears" ? <ArrearsReportView /> : null}
      {kind === "collections" ? <CollectionsReportView /> : null}
      {kind === "cashBook" ? <CashBookView /> : null}
      {kind === "register" ? <RegisterReportView campusOnly={access.data.scope === "CAMPUS"} /> : null}
    </div>
  );
}
