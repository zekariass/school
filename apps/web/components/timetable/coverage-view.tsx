"use client";

import { CheckCircle2Icon, CircleAlertIcon, ClipboardListIcon, UserXIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { CheckboxField } from "@/components/school/fields";
import { StatTile } from "@/components/school/stat-tile";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { allComplete, incompleteFirst, rowIssues, summarizeCoverage } from "@/lib/timetable/coverage";
import type { ClassCoverage } from "@/lib/timetable/queries";

/**
 * Periods placed against the weekly periods each class needs, per class and subject, exactly as the API computed them
 * (`GET .../versions/{id}/coverage`). The classes that still need work come first.
 */
export function CoverageView({
  rows,
  pending,
  error,
  onRetry,
}: {
  rows: readonly ClassCoverage[] | undefined;
  pending: boolean;
  error: unknown;
  onRetry: () => void;
}) {
  const t = useTranslations("school.timetable.coverage");
  const [onlyIncomplete, setOnlyIncomplete] = useState(false);
  if (pending) return <LoadingRows rows={3} />;
  if (error || !rows) return <ErrorNotice message={errorMessage(error, t("loadFailed"))} onRetry={onRetry} />;
  if (rows.length === 0) return <EmptyNotice icon={ClipboardListIcon}>{t("empty")}</EmptyNotice>;
  const summary = summarizeCoverage(rows);
  const shown = incompleteFirst(rows).filter((r) => !onlyIncomplete || !r.complete);
  return (
    <div className="flex flex-col gap-4">
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <StatTile icon={CheckCircle2Icon} tone="meadow" value={summary.complete} label={t("tiles.complete")} testId="coverage-complete" />
        <StatTile icon={CircleAlertIcon} tone="sunshine" value={summary.incomplete} label={t("tiles.incomplete")} testId="coverage-incomplete" />
        <StatTile icon={ClipboardListIcon} tone="sky" value={summary.periodsMissing} label={t("tiles.missing")} testId="coverage-missing" />
        <StatTile icon={UserXIcon} tone="coral" value={summary.lessonsWithoutTeacher} label={t("tiles.noTeacher")} testId="coverage-no-teacher" />
      </div>
      {allComplete(rows) ? (
        <p role="status" className="text-sm font-medium text-primary">
          {t("allComplete")}
        </p>
      ) : (
        <CheckboxField label={t("onlyIncomplete")} checked={onlyIncomplete} onChange={setOnlyIncomplete} />
      )}
      <ul className="flex flex-col gap-3">
        {shown.map((row) => (
          <li key={row.classId}>
            <Card className="shadow-none">
              <CardContent className="flex flex-col gap-3">
                <div className="flex flex-wrap items-center gap-2">
                  <h3 className="text-lg font-bold">{row.className ?? t("unknownClass")}</h3>
                  <Badge variant={row.complete ? "default" : "outline"}>{row.complete ? t("complete") : t("incomplete")}</Badge>
                  {row.lessonsWithoutTeacher > 0 ? <Badge variant="outline">{t("withoutTeacher", { count: row.lessonsWithoutTeacher })}</Badge> : null}
                </div>
                {row.subjects.length === 0 ? (
                  <p className="text-sm text-muted-foreground">{t("noSubjects")}</p>
                ) : (
                  <div className="overflow-x-auto">
                    <table className="w-full text-sm">
                      <caption className="sr-only">{t("tableOf", { name: row.className ?? "" })}</caption>
                      <thead>
                        <tr className="text-muted-foreground">
                          <th scope="col" className="py-1.5 pe-3 text-start font-semibold">{t("subject")}</th>
                          <th scope="col" className="py-1.5 pe-3 text-start font-semibold">{t("placed")}</th>
                          <th scope="col" className="py-1.5 text-start font-semibold">{t("status")}</th>
                        </tr>
                      </thead>
                      <tbody>
                        {row.subjects.map((s) => (
                          <tr key={s.subjectId} className="border-t">
                            <td className="py-1.5 pe-3 font-medium">{s.subjectName ?? t("unknownSubject")}</td>
                            <td className="py-1.5 pe-3 tabular-nums">{t("placedOf", { placed: s.placed, required: s.required })}</td>
                            <td className="py-1.5">
                              <span className="flex flex-wrap items-center gap-1.5">
                                <Badge variant={s.status === "COMPLETE" ? "default" : "outline"}>{t(`rowStatus.${s.status}`)}</Badge>
                                {rowIssues(s)
                                  .filter((issue) => issue === "OVER_MAX_PER_DAY" || issue === "DOUBLE_MISSING")
                                  .map((issue) => (
                                    <Badge key={issue} variant="outline">
                                      {t(`issues.${issue}`, { max: s.maxPerDay })}
                                    </Badge>
                                  ))}
                              </span>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </CardContent>
            </Card>
          </li>
        ))}
      </ul>
    </div>
  );
}
