"use client";

import { useQuery } from "@tanstack/react-query";
import { BellRingIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import {
  SMS_GC_MS,
  SUMMARY_HOURS,
  acknowledgeSmsAlert,
  alertKind,
  fetchSmsSummary,
  smk,
  summarizeDelivery,
  type SmsAlert,
  type SmsOverview,
} from "@/lib/console/sms";
import { ProblemNotice } from "./problem-notice";
import { EmptyNotice, LoadingRows } from "./states";
import { useSubmit } from "./use-submit";

/**
 * What was delivered: counts per provider, country and status, the most common failure codes and the open alerts. Counts and short
 * codes only: no number, no code, no text is ever in the answer. Kept in memory for a minute.
 */
export function SmsDelivery({ canManage }: { overview: SmsOverview; canManage: boolean }) {
  const t = useTranslations("console.sms");
  const [hours, setHours] = useState<number>(SUMMARY_HOURS[0]);
  const summary = useQuery({ queryKey: smk.summary(hours), queryFn: () => fetchSmsSummary(hours), gcTime: SMS_GC_MS });

  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-wrap items-center gap-2" role="group" aria-label={t("delivery.window")}>
        {SUMMARY_HOURS.map((h) => (
          <Button key={h} variant={h === hours ? "default" : "outline"} className="min-h-11" aria-pressed={h === hours} onClick={() => setHours(h)}>
            {t("delivery.hours", { hours: h })}
          </Button>
        ))}
      </div>
      {summary.isPending ? <LoadingRows /> : null}
      {summary.isError ? <ProblemNotice error={summary.error} fallback={t("loadFailed")} /> : null}
      {summary.data ? <Totals counts={summary.data.counts} errors={summary.data.errors} alerts={summary.data.openAlerts} canManage={canManage} /> : null}
    </div>
  );
}

export function Totals({
  counts,
  errors,
  alerts,
  canManage,
}: {
  counts: Parameters<typeof summarizeDelivery>[0];
  errors: { providerId: string; countryCode: string; errorCode: string; count: number }[];
  alerts: SmsAlert[];
  canManage: boolean;
}) {
  const t = useTranslations("console.sms");
  const totals = summarizeDelivery(counts);
  const tiles = [
    ["accepted", totals.accepted],
    ["delivered", totals.delivered],
    ["undelivered", totals.undelivered],
    ["rejected", totals.rejected],
    ["failed", totals.failed],
    ["refused", totals.refused],
  ] as const;
  return (
    <div className="flex flex-col gap-6">
      <Alerts alerts={alerts} canManage={canManage} />
      <section className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6" aria-label={t("delivery.totals")}>
        {tiles.map(([name, value]) => (
          <Card key={name} data-testid={`sms-total-${name}`}>
            <CardHeader>
              <CardDescription>{t(`delivery.status.${name}`)}</CardDescription>
              <CardTitle className="text-3xl tabular-nums">{value}</CardTitle>
            </CardHeader>
          </Card>
        ))}
      </section>
      <p className="text-sm text-muted-foreground" role="status">
        {totals.deliveryRate === null ? t("delivery.noReceipts") : t("delivery.rate", { percent: Math.round(totals.deliveryRate * 100) })}
      </p>
      {totals.rows.length === 0 ? (
        <EmptyNotice>{t("delivery.empty")}</EmptyNotice>
      ) : (
        <section className="flex flex-col gap-3">
          <h2 className="text-lg font-semibold">{t("delivery.perProvider")}</h2>
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("delivery.provider")}</TableHead>
                  <TableHead>{t("delivery.country")}</TableHead>
                  {(["accepted", "delivered", "undelivered", "rejected", "failed", "refused"] as const).map((s) => (
                    <TableHead key={s} className="text-end">
                      {t(`delivery.status.${s}`)}
                    </TableHead>
                  ))}
                </TableRow>
              </TableHeader>
              <TableBody>
                {totals.rows.map((r) => (
                  <TableRow key={`${r.providerId}|${r.countryCode}`}>
                    <TableCell className="font-mono text-sm">{r.providerId || "—"}</TableCell>
                    <TableCell className="font-mono text-sm">{r.countryCode || "—"}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.accepted}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.delivered}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.undelivered}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.rejected}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.failed}</TableCell>
                    <TableCell className="text-end tabular-nums">{r.refused}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        </section>
      )}
      {errors.length > 0 ? (
        <section className="flex flex-col gap-3">
          <h2 className="text-lg font-semibold">{t("delivery.reasons")}</h2>
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("delivery.provider")}</TableHead>
                  <TableHead>{t("delivery.country")}</TableHead>
                  <TableHead>{t("delivery.reason")}</TableHead>
                  <TableHead className="text-end">{t("delivery.count")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {errors.map((e) => (
                  <TableRow key={`${e.providerId}|${e.countryCode}|${e.errorCode}`}>
                    <TableCell className="font-mono text-sm">{e.providerId || "—"}</TableCell>
                    <TableCell className="font-mono text-sm">{e.countryCode || "—"}</TableCell>
                    <TableCell className="font-mono text-sm">{e.errorCode}</TableCell>
                    <TableCell className="text-end tabular-nums">{e.count}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        </section>
      ) : null}
    </div>
  );
}

function Alerts({ alerts, canManage }: { alerts: SmsAlert[]; canManage: boolean }) {
  const t = useTranslations("console.sms");
  const formatInstant = useFormatInstant();
  const ack = useSubmit<string, void>({
    mutationFn: (id) => acknowledgeSmsAlert(id),
    invalidate: [["sms", "summary"], smk.overview],
    successMessage: t("alerts.acknowledged"),
    errorFallback: t("saveFailed"),
    gcTime: 0,
  });
  if (alerts.length === 0) {
    return (
      <p className="text-sm text-muted-foreground" role="status">
        {t("alerts.none")}
      </p>
    );
  }
  return (
    <section className="flex flex-col gap-3" aria-label={t("alerts.title")}>
      <h2 className="flex items-center gap-2 text-lg font-semibold">
        <BellRingIcon className="size-5 text-destructive" aria-hidden />
        {t("alerts.title")}
      </h2>
      <ul className="flex flex-col gap-2" data-testid="sms-alerts">
        {alerts.map((a) => (
          <li key={a.id} className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-destructive/40 bg-destructive/5 p-3">
            <div className="min-w-0">
              <p className="font-medium">
                {t(`alerts.kind.${alertKind(a.kind)}`)}
                {a.countryCode ? <span className="ms-2 font-mono text-sm">{a.countryCode}</span> : null}
                {a.providerId ? <span className="ms-2 font-mono text-sm">{a.providerId}</span> : null}
              </p>
              <p className="text-sm text-muted-foreground">{t("alerts.seen", { when: formatInstant(a.lastSeenAt), count: a.occurrences })}</p>
              <p className="text-sm text-muted-foreground">{t(`alerts.meaning.${alertKind(a.kind)}`)}</p>
            </div>
            <div className="flex items-center gap-2">
              <Badge variant="destructive">{t("alerts.open")}</Badge>
              {canManage ? (
                <Button variant="outline" onClick={() => ack.mutate(a.id)} disabled={ack.isPending}>
                  {t("alerts.acknowledge")}
                </Button>
              ) : null}
            </div>
          </li>
        ))}
      </ul>
    </section>
  );
}
