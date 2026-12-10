"use client";

import { useQuery } from "@tanstack/react-query";
import { ActivityIcon, RefreshCwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { useDataSaver } from "@/components/data-saver";
import { scaleInterval } from "@/lib/data-saver";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { alertKind } from "@/lib/console/sms";
import { HEALTH_POLL_MS, formatDuration, jobHealth, needsAttention, sortJobs } from "@/lib/console/health";
import { PLATFORM_GC_MS, fetchHealth, pak, type HealthOverview } from "@/lib/console/platform-admin";
import { ProblemNotice } from "./problem-notice";
import { LoadingRows } from "./states";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";

/** System health: readiness, scheduled jobs and the counts of what is stuck or failing. Refreshes every minute while the tab is visible. */
export function HealthView() {
  const t = useTranslations("console");
  const { saver } = useDataSaver();
  const health = useQuery({
    queryKey: pak.health,
    queryFn: fetchHealth,
    // Polling pauses while the tab is hidden (the default for refetchInterval).
    refetchInterval: scaleInterval(HEALTH_POLL_MS, saver),
    refetchIntervalInBackground: false,
    gcTime: PLATFORM_GC_MS,
  });

  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader
        icon={ActivityIcon}
        title={t("health.title")}
        description={t("health.subtitle")}
        actions={
          <Button variant="outline" onClick={() => void health.refetch()} disabled={health.isFetching}>
            <RefreshCwIcon className={`size-4 ${health.isFetching ? "animate-spin" : ""}`} aria-hidden />
            {t("health.refresh")}
          </Button>
        }
      />
      {health.isPending ? <LoadingRows /> : null}
      {health.isError ? <ProblemNotice error={health.error} fallback={t("loadFailed")} /> : null}
      {health.data ? <HealthPanel health={health.data} /> : null}
    </div>
  );
}

export function HealthPanel({ health }: { health: HealthOverview }) {
  const t = useTranslations("console");
  const formatInstant = useFormatInstant();
  const when = (instant: string | undefined) => (instant ? formatInstant(instant) : "—");
  const readiness = [
    ["database", health.readiness.database],
    ["redis", health.readiness.redis],
    ["objectStorage", health.readiness.objectStorage],
  ] as const;

  return (
    <div className="flex flex-col gap-6">
      <p className="text-sm text-muted-foreground" role="status">
        {needsAttention(health) ? t("health.attention") : t("health.allClear")} · {t("health.generatedAt", { when: when(health.generatedAt) })}
      </p>

      <section className="grid gap-4 sm:grid-cols-3" aria-label={t("health.readiness")}>
        {readiness.map(([name, state]) => (
          <Card key={name}>
            <CardHeader>
              <CardDescription>{t(`health.component.${name}`)}</CardDescription>
              <CardTitle>
                <Badge variant={state === "UP" ? "default" : "destructive"}>{t(`health.state.${state}`)}</Badge>
              </CardTitle>
            </CardHeader>
          </Card>
        ))}
      </section>

      <section className="grid gap-4 sm:grid-cols-3">
        <Card>
          <CardHeader>
            <CardDescription>{t("health.publications")}</CardDescription>
            <CardTitle className="text-3xl tabular-nums">{health.eventPublications.incomplete}</CardTitle>
          </CardHeader>
          <CardContent className="text-sm text-muted-foreground">
            {health.eventPublications.oldestIncompleteAt
              ? t("health.oldest", { when: when(health.eventPublications.oldestIncompleteAt) })
              : t("health.none")}
          </CardContent>
        </Card>
        <Card>
          <CardHeader>
            <CardDescription>{t("health.importsFailed")}</CardDescription>
            <CardTitle className="text-3xl tabular-nums">{health.imports.failedLast7Days}</CardTitle>
          </CardHeader>
          <CardContent className="text-sm text-muted-foreground">{t("health.last7Days")}</CardContent>
        </Card>
      </section>

      <section className="flex flex-col gap-3">
        <h2 className="text-lg font-semibold">{t("health.deliveries")}</h2>
        <div className="rounded-2xl border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("support.view.channel")}</TableHead>
                <TableHead className="text-end">{t("health.last24Hours")}</TableHead>
                <TableHead className="text-end">{t("health.last7Days")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {health.failedDeliveries.map((d) => (
                <TableRow key={d.channel}>
                  <TableCell>{d.channel}</TableCell>
                  <TableCell className="text-end tabular-nums">{d.last24Hours}</TableCell>
                  <TableCell className="text-end tabular-nums">{d.last7Days}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      </section>

      <section className="flex flex-col gap-3" aria-label={t("health.sms.title")} data-testid="health-sms">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="text-lg font-semibold">{t("health.sms.title")}</h2>
          <Link href="/platform/sms" className="inline-flex min-h-11 items-center text-sm font-semibold text-primary underline-offset-4 hover:underline">
            {t("health.sms.manage")}
          </Link>
        </div>
        {health.sms.openAlerts.length > 0 ? (
          <ul className="flex flex-col gap-2" aria-label={t("health.sms.alerts")}>
            {health.sms.openAlerts.map((a) => (
              <li key={a.kind} className="flex flex-wrap items-center gap-2 rounded-2xl border border-destructive/40 bg-destructive/5 p-3 text-sm">
                <Badge variant="destructive">{a.count}</Badge>
                <span className="font-medium">{t(`sms.alerts.kind.${alertKind(a.kind)}`)}</span>
                <span className="text-muted-foreground">{when(a.lastSeenAt)}</span>
              </li>
            ))}
          </ul>
        ) : null}
        {health.sms.last24Hours.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("health.sms.empty")}</p>
        ) : (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("health.sms.provider")}</TableHead>
                  <TableHead>{t("health.sms.country")}</TableHead>
                  <TableHead>{t("health.sms.status")}</TableHead>
                  <TableHead className="text-end">{t("health.sms.count")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {health.sms.last24Hours.map((c) => (
                  <TableRow key={`${c.providerId}|${c.countryCode}|${c.status}`}>
                    <TableCell className="font-mono text-sm">{c.providerId || "—"}</TableCell>
                    <TableCell className="font-mono text-sm">{c.countryCode || "—"}</TableCell>
                    <TableCell className="font-mono text-xs">{c.status}</TableCell>
                    <TableCell className="text-end tabular-nums">{c.count}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </section>

      <section className="flex flex-col gap-3">
        <h2 className="text-lg font-semibold">{t("health.jobs")}</h2>
        <div className="rounded-2xl border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("health.job")}</TableHead>
                <TableHead>{t("health.jobState")}</TableHead>
                <TableHead>{t("health.lastStarted")}</TableHead>
                <TableHead>{t("health.lastFinished")}</TableHead>
                <TableHead>{t("health.duration")}</TableHead>
                <TableHead>{t("health.exception")}</TableHead>
                <TableHead className="text-end">{t("health.runs")}</TableHead>
                <TableHead className="text-end">{t("health.failures")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {sortJobs(health.jobs).map((job) => {
                const state = jobHealth(job);
                return (
                  <TableRow key={job.name}>
                    <TableCell className="font-mono text-sm">{job.name}</TableCell>
                    <TableCell>
                      <Badge variant={state === "failing" ? "destructive" : state === "ok" ? "default" : "outline"}>
                        {t(`health.jobStateValue.${state}`)}
                      </Badge>
                    </TableCell>
                    <TableCell className="whitespace-nowrap">{when(job.lastStartedAt)}</TableCell>
                    <TableCell className="whitespace-nowrap">{when(job.lastFinishedAt)}</TableCell>
                    <TableCell className="whitespace-nowrap">{formatDuration(job.lastDurationMs)}</TableCell>
                    <TableCell className="font-mono text-xs">{job.lastErrorClass ?? "—"}</TableCell>
                    <TableCell className="text-end tabular-nums">{job.runsTotal}</TableCell>
                    <TableCell className="text-end tabular-nums">{job.failuresTotal}</TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>
        </div>
      </section>
    </div>
  );
}
