"use client";

import { LifeBuoyIcon } from "lucide-react";
import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { useDisplayPlace } from "@/components/display-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import {
  PLATFORM_GC_MS,
  fetchMySessions,
  fetchOversight,
  pak,
  type OversightFilters,
  type SupportOversight,
} from "@/lib/console/platform-admin";
import { EMPTY_OVERSIGHT, oversightFromDraft, type OversightDraft, type OversightProblems } from "@/lib/console/support";
import { shortId } from "@/lib/short-id";
import { useCan } from "./console-context";
import { FormField } from "./form-field";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "./states";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";

const FALLBACK_ZONE = "UTC";

/** `/platform/support`: the agent's own open views, and for people with `audit.read` the oversight list of every view. */
export function SupportSessionsView() {
  const t = useTranslations("console");
  const canOpen = useCan(P.supportView);
  const canOversee = useCan(P.auditRead);
  return (
    <div className={pageContainerClass("wide", "gap-8")}>
      <PageHeader icon={LifeBuoyIcon} title={t("support.title")} description={t("support.subtitle")} />
      {canOpen ? <MySessions /> : null}
      {canOversee ? <Oversight /> : null}
    </div>
  );
}

function MySessions() {
  const t = useTranslations("console");
  const formatInstant = useFormatInstant();
  const mine = useQuery({ queryKey: pak.mySessions, queryFn: fetchMySessions, gcTime: PLATFORM_GC_MS });

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("support.mine.title")}</CardTitle>
        <CardDescription>{t("support.mine.hint")}</CardDescription>
      </CardHeader>
      <CardContent>
        {mine.isPending ? (
          <LoadingRows rows={1} />
        ) : mine.isError ? (
          <ErrorNotice message={errorMessage(mine.error, t("loadFailed"))} onRetry={() => void mine.refetch()} />
        ) : mine.data.length === 0 ? (
          <EmptyNotice>{t("support.mine.empty")}</EmptyNotice>
        ) : (
          <ul className="flex flex-col gap-2">
            {mine.data.map((session) => (
              <li key={session.id} className="flex flex-wrap items-center justify-between gap-3 rounded-xl border p-3">
                <div>
                  <div className="font-semibold">{t(`support.reasonCode.${session.reasonCode}`)}</div>
                  <div className="text-sm text-muted-foreground">
                    {t("support.mine.until", { when: formatInstant(session.expiresAt) })}
                  </div>
                </div>
                <Button asChild variant="outline">
                  <Link href={`/platform/support/${session.id}`}>{t("support.mine.resume")}</Link>
                </Button>
              </li>
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}

function Oversight() {
  const t = useTranslations("console");
  const zone = useDisplayPlace()?.timeZone ?? FALLBACK_ZONE;
  const [draft, setDraft] = useState<OversightDraft>(EMPTY_OVERSIGHT);
  const [problems, setProblems] = useState<OversightProblems>({});
  const [filters, setFilters] = useState<OversightFilters>({});

  const set = (field: keyof OversightDraft) => (event: React.ChangeEvent<HTMLInputElement>) =>
    setDraft((d) => ({ ...d, [field]: event.target.value }));
  const problem = (field: keyof OversightDraft) => {
    const code = problems[field];
    return code ? t(`audit.problems.${code}`, { zone }) : null;
  };

  return (
    <section className="flex flex-col gap-4">
      <div>
        <h2 className="text-xl font-bold">{t("support.oversight.title")}</h2>
        <p className="text-muted-foreground">{t("support.oversight.hint")}</p>
      </div>
      <form
        noValidate
        className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4 lg:items-start"
        onSubmit={(event) => {
          event.preventDefault();
          const result = oversightFromDraft(draft, zone);
          if (result.ok) {
            setProblems({});
            setFilters(result.filters);
          } else {
            setProblems(result.problems);
          }
        }}
      >
        <FormField label={t("support.oversight.agentId")} error={problem("agentId")}>
          {(props) => <Input {...props} className="font-mono" value={draft.agentId} spellCheck={false} autoComplete="off" onChange={set("agentId")} />}
        </FormField>
        <FormField label={t("support.oversight.targetId")} error={problem("targetUserId")}>
          {(props) => <Input {...props} className="font-mono" value={draft.targetUserId} spellCheck={false} autoComplete="off" onChange={set("targetUserId")} />}
        </FormField>
        <FormField label={t("audit.from")} error={problem("fromLocal")}>
          {(props) => <Input {...props} type="datetime-local" value={draft.fromLocal} onChange={set("fromLocal")} />}
        </FormField>
        <FormField label={t("audit.to")} error={problem("toLocal")}>
          {(props) => <Input {...props} type="datetime-local" value={draft.toLocal} onChange={set("toLocal")} />}
        </FormField>
        <p className="text-sm text-muted-foreground sm:col-span-2 lg:col-span-4">{t("audit.zoneNote", { zone })}</p>
        <div className="flex gap-2">
          <Button type="submit">{t("audit.apply")}</Button>
          <Button
            type="button"
            variant="outline"
            onClick={() => {
              setDraft(EMPTY_OVERSIGHT);
              setProblems({});
              setFilters({});
            }}
          >
            {t("audit.reset")}
          </Button>
        </div>
      </form>
      <OversightTable filters={filters} zone={zone} />
    </section>
  );
}

export function OversightTable({ filters, zone }: { filters: OversightFilters; zone: string }) {
  const t = useTranslations("console");
  const list = useInfiniteQuery({
    queryKey: pak.oversight(filters),
    queryFn: ({ pageParam }) => fetchOversight(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor,
    gcTime: PLATFORM_GC_MS,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];

  if (list.isPending) return <LoadingRows />;
  if (list.isError) return <ErrorNotice message={errorMessage(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} />;
  if (rows.length === 0) return <EmptyNotice>{t("support.oversight.empty")}</EmptyNotice>;
  return (
    <>
      <div className="rounded-2xl border">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("support.oversight.opened")}</TableHead>
              <TableHead>{t("support.oversight.agent")}</TableHead>
              <TableHead>{t("support.oversight.target")}</TableHead>
              <TableHead>{t("support.oversight.reason")}</TableHead>
              <TableHead>{t("support.oversight.state")}</TableHead>
              <TableHead className="text-end">{t("support.oversight.reads")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {rows.map((row) => (
              <OversightRow key={row.id} row={row} zone={zone} />
            ))}
          </TableBody>
        </Table>
      </div>
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => void list.fetchNextPage()} />
    </>
  );
}

function OversightRow({ row, zone }: { row: SupportOversight; zone: string }) {
  const t = useTranslations("console");
  const formatInstant = useFormatInstant(zone);
  return (
    <TableRow>
      <TableCell className="whitespace-nowrap align-top">
        {formatInstant(row.openedAt)}
        {row.lastReadAt ? (
          <div className="text-xs text-muted-foreground">{t("support.oversight.lastRead", { when: formatInstant(row.lastReadAt) })}</div>
        ) : null}
      </TableCell>
      <TableCell className="align-top">
        <div>{row.agentDisplayName ?? "—"}</div>
        <div className="font-mono text-xs text-muted-foreground" title={row.agentId}>
          {shortId(row.agentId)}
        </div>
      </TableCell>
      <TableCell className="align-top font-mono text-xs" title={row.targetUserId}>
        {shortId(row.targetUserId)}
      </TableCell>
      <TableCell className="align-top">
        <div className="font-semibold">{t(`support.reasonCode.${row.reasonCode}`)}</div>
        <p className="max-w-md whitespace-pre-wrap break-words text-sm">{row.reason}</p>
      </TableCell>
      <TableCell className="align-top">
        <Badge variant={row.state === "OPEN" ? "default" : "outline"}>{t(`support.state.${row.state}`)}</Badge>
      </TableCell>
      <TableCell className="text-end align-top">{row.readCount}</TableCell>
    </TableRow>
  );
}
