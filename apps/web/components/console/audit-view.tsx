"use client";

import { ScrollTextIcon } from "lucide-react";
import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { useDisplayPlace } from "@/components/display-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePathname, useRouter } from "@/i18n/navigation";
import {
  ACTION_CHIPS,
  EMPTY_DRAFT,
  auditApiQuery,
  auditFiltersToQuery,
  draftFromFilters,
  filtersFromDraft,
  parseAuditFilters,
  toggleActionPrefix,
  type AuditDraft,
  type AuditFilterValues,
  type AuditProblems,
} from "@/lib/console/audit-filters";
import { errorMessage } from "@/lib/console/errors";
import { PLATFORM_GC_MS, fetchAuditCounts, pak } from "@/lib/console/platform-admin";
import { fetchAudit, queryKeys, type AuditEntry } from "@/lib/console/queries";
import { cn } from "@/lib/utils";
import { shortId } from "@/lib/short-id";
import { FormField } from "./form-field";
import { ProblemNotice } from "./problem-notice";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "./states";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";

/** The time zone times are shown and picked in when the place is unknown (never the browser's). */
const FALLBACK_ZONE = "UTC";

/** The audit-log viewer: filters live in the URL (ids, codes and instants only), the list is keyset-paginated. */
export function AuditView() {
  const search = useSearchParams();
  const pathname = usePathname();
  const router = useRouter();
  const zone = useDisplayPlace()?.timeZone ?? FALLBACK_ZONE;
  const filters = useMemo(() => parseAuditFilters(search), [search]);

  function apply(next: AuditFilterValues) {
    const query = auditFiltersToQuery(next);
    router.replace(query ? `${pathname}?${query}` : pathname);
  }

  return <AuditScreen filters={filters} timeZone={zone} onApply={apply} />;
}

/** The screen without the URL wiring (the tests render this). */
export function AuditScreen({
  filters,
  timeZone,
  onApply,
}: {
  filters: AuditFilterValues;
  timeZone: string;
  onApply: (filters: AuditFilterValues) => void;
}) {
  const t = useTranslations("console");
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={ScrollTextIcon} title={t("audit.title")} description={t("audit.subtitle")} />
      <p className="-mt-3 text-sm text-muted-foreground">{t("audit.noText")}</p>
      <AuditFilterForm
        // A change of the URL (a chip, "filter by this", reset) starts the form over from the new filters.
        key={auditFiltersToQuery(filters)}
        filters={filters}
        timeZone={timeZone}
        onApply={onApply}
      />
      {filters.actionPrefix === SAFEGUARDING_PREFIX ? <AuditCounts filters={filters} /> : null}
      <AuditList filters={filters} timeZone={timeZone} onApply={onApply} />
    </div>
  );
}

/** The prefix of the safeguarding reads (S7.3: they are listed by this viewer and counted per action). */
const SAFEGUARDING_PREFIX = "safeguarding.";

/** Counts per action and outcome of what matches the prefix, school and range (the API's default range is the last 30 days; at most a year). */
export function AuditCounts({ filters }: { filters: AuditFilterValues }) {
  const t = useTranslations("console");
  const range = { actionPrefix: filters.actionPrefix, schoolId: filters.schoolId, from: filters.from, to: filters.to };
  const counts = useQuery({
    queryKey: pak.auditCounts(auditApiQuery(range)),
    queryFn: () => fetchAuditCounts(range),
    gcTime: PLATFORM_GC_MS,
  });

  return (
    <section className="flex flex-col gap-3" aria-label={t("audit.counts.title")}>
      <div>
        <h2 className="text-lg font-semibold">{t("audit.counts.title")}</h2>
        <p className="text-sm text-muted-foreground">{filters.from || filters.to ? t("audit.counts.hintRange") : t("audit.counts.hintDefault")}</p>
      </div>
      {counts.isPending ? (
        <LoadingRows rows={2} />
      ) : counts.isError ? (
        <ProblemNotice error={counts.error} fallback={t("loadFailed")} />
      ) : counts.data.length === 0 ? (
        <EmptyNotice>{t("audit.counts.empty")}</EmptyNotice>
      ) : (
        <div className="rounded-2xl border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("audit.action")}</TableHead>
                <TableHead className="text-end">{t("audit.counts.success")}</TableHead>
                <TableHead className="text-end">{t("audit.counts.denied")}</TableHead>
                <TableHead className="text-end">{t("audit.counts.failure")}</TableHead>
                <TableHead className="text-end">{t("audit.counts.total")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {counts.data.map((row) => (
                <TableRow key={row.action}>
                  <TableCell className="font-mono text-sm">{row.action}</TableCell>
                  <TableCell className="text-end tabular-nums">{row.success}</TableCell>
                  <TableCell className="text-end tabular-nums">{row.denied}</TableCell>
                  <TableCell className="text-end tabular-nums">{row.failure}</TableCell>
                  <TableCell className="text-end font-semibold tabular-nums">{row.total}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </section>
  );
}

export function AuditFilterForm({
  filters,
  timeZone,
  onApply,
}: {
  filters: AuditFilterValues;
  timeZone: string;
  onApply: (filters: AuditFilterValues) => void;
}) {
  const t = useTranslations("console");
  const [draft, setDraft] = useState<AuditDraft>(() => draftFromFilters(filters, timeZone));
  const [problems, setProblems] = useState<AuditProblems>({});

  const set = (field: keyof AuditDraft) => (event: React.ChangeEvent<HTMLInputElement>) =>
    setDraft((d) => ({ ...d, [field]: event.target.value }));
  const problem = (field: keyof AuditDraft) => {
    const code = problems[field];
    return code ? t(`audit.problems.${code}`, { zone: timeZone }) : null;
  };

  return (
    <form
      className="flex flex-col gap-4"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        const result = filtersFromDraft(draft, timeZone);
        if (result.ok) {
          setProblems({});
          onApply(result.filters);
        } else {
          setProblems(result.problems);
        }
      }}
    >
      <div className="flex flex-wrap items-center gap-2" role="group" aria-label={t("audit.quick")}>
        <span className="text-sm font-semibold text-muted-foreground">{t("audit.quick")}</span>
        {ACTION_CHIPS.map((prefix) => {
          const active = filters.actionPrefix === prefix;
          return (
            <Button
              key={prefix}
              type="button"
              size="sm"
              variant={active ? "default" : "outline"}
              aria-pressed={active}
              className="font-mono"
              onClick={() => onApply(toggleActionPrefix(filters, prefix))}
            >
              {prefix}
            </Button>
          );
        })}
      </div>

      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        <FormField label={t("audit.actorId")} error={problem("actorUserId")}>
          {(props) => (
            <Input {...props} className="font-mono" value={draft.actorUserId} spellCheck={false} autoComplete="off" onChange={set("actorUserId")} />
          )}
        </FormField>
        <FormField label={t("audit.action")} hint={t("audit.actionHint")} error={problem("actionPrefix")}>
          {(props) => (
            <Input {...props} className="font-mono" value={draft.actionPrefix} spellCheck={false} autoComplete="off" onChange={set("actionPrefix")} />
          )}
        </FormField>
        <FormField label={t("audit.schoolId")} error={problem("schoolId")}>
          {(props) => (
            <Input {...props} className="font-mono" value={draft.schoolId} spellCheck={false} autoComplete="off" onChange={set("schoolId")} />
          )}
        </FormField>
        <FormField label={t("audit.targetType")} error={problem("targetType")}>
          {(props) => (
            <Input {...props} className="font-mono" value={draft.targetType} spellCheck={false} autoComplete="off" onChange={set("targetType")} />
          )}
        </FormField>
        <FormField label={t("audit.targetId")} error={problem("targetId")}>
          {(props) => (
            <Input {...props} className="font-mono" value={draft.targetId} spellCheck={false} autoComplete="off" onChange={set("targetId")} />
          )}
        </FormField>
        <div className="hidden lg:block" aria-hidden />
        <FormField label={t("audit.from")} error={problem("fromLocal")}>
          {(props) => <Input {...props} type="datetime-local" value={draft.fromLocal} onChange={set("fromLocal")} />}
        </FormField>
        <FormField label={t("audit.to")} error={problem("toLocal")}>
          {(props) => <Input {...props} type="datetime-local" value={draft.toLocal} onChange={set("toLocal")} />}
        </FormField>
        <p className="text-sm text-muted-foreground sm:col-span-2 lg:col-span-1 lg:self-end">
          {t("audit.zoneNote", { zone: timeZone })}
        </p>
      </div>

      <div className="flex gap-2">
        <Button type="submit">{t("audit.apply")}</Button>
        <Button
          type="button"
          variant="outline"
          onClick={() => {
            setDraft(EMPTY_DRAFT);
            setProblems({});
            onApply({});
          }}
        >
          {t("audit.reset")}
        </Button>
      </div>
    </form>
  );
}

function AuditList({
  filters,
  timeZone,
  onApply,
}: {
  filters: AuditFilterValues;
  timeZone: string;
  onApply: (filters: AuditFilterValues) => void;
}) {
  const t = useTranslations("console");
  const audit = useInfiniteQuery({
    queryKey: queryKeys.audit(filters),
    queryFn: ({ pageParam }) => fetchAudit(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor,
  });
  const rows = audit.data?.pages.flatMap((p) => p.items) ?? [];

  if (audit.isPending) return <LoadingRows />;
  if (audit.isError) {
    return <ErrorNotice message={errorMessage(audit.error, t("loadFailed"))} onRetry={() => void audit.refetch()} />;
  }
  if (rows.length === 0) return <EmptyNotice>{t("audit.empty")}</EmptyNotice>;

  return (
    <>
      <div className="rounded-2xl border">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("audit.when")}</TableHead>
              <TableHead>{t("audit.action")}</TableHead>
              <TableHead>{t("audit.outcome")}</TableHead>
              <TableHead>{t("audit.actor")}</TableHead>
              <TableHead>{t("audit.school")}</TableHead>
              <TableHead>{t("audit.target")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {rows.map((entry) => (
              <AuditRow key={entry.id} entry={entry} filters={filters} timeZone={timeZone} onApply={onApply} />
            ))}
          </TableBody>
        </Table>
      </div>
      <LoadMore
        hasMore={!!audit.hasNextPage}
        loading={audit.isFetchingNextPage}
        onClick={() => void audit.fetchNextPage()}
      />
    </>
  );
}

/** The part of an entry that is shown as JSON: before/after of a change, metadata, the request id. No text is stored in audit rows. */
export function entryDetails(entry: AuditEntry): Record<string, unknown> | null {
  const details: Record<string, unknown> = {
    ...(entry.changes != null ? { changes: entry.changes } : {}),
    ...(entry.metadata != null ? { metadata: entry.metadata } : {}),
    ...(entry.impersonatorUserId ? { impersonatorUserId: entry.impersonatorUserId } : {}),
    ...(entry.requestId ? { requestId: entry.requestId } : {}),
  };
  return Object.keys(details).length ? details : null;
}

function AuditRow({
  entry,
  filters,
  timeZone,
  onApply,
}: {
  entry: AuditEntry;
  filters: AuditFilterValues;
  timeZone: string;
  onApply: (filters: AuditFilterValues) => void;
}) {
  const t = useTranslations("console");
  const formatInstant = useFormatInstant(timeZone);
  const details = entryDetails(entry);
  const { actorUserId, schoolId, targetId, targetType } = entry;

  return (
    <TableRow>
      <TableCell className="whitespace-nowrap align-top">{formatInstant(entry.occurredAt)}</TableCell>
      <TableCell className="align-top">
        <div className="font-mono text-sm">{entry.action}</div>
        {details ? (
          <details className="mt-1">
            <summary className="cursor-pointer text-xs font-semibold text-muted-foreground">{t("audit.details")}</summary>
            <pre className="mt-2 max-h-80 max-w-md overflow-auto rounded-xl bg-muted p-3 font-mono text-xs" dir="ltr">
              {JSON.stringify(details, null, 2)}
            </pre>
          </details>
        ) : null}
      </TableCell>
      <TableCell className="align-top">
        <Badge variant={entry.outcome === "SUCCESS" ? "default" : "destructive"}>{entry.outcome}</Badge>
      </TableCell>
      <TableCell className="align-top">
        {actorUserId ? (
          <IdButton
            id={actorUserId}
            label={t("audit.filterActor")}
            onClick={() => onApply({ ...filters, actorUserId })}
          />
        ) : (
          "—"
        )}
        {entry.actorRoles?.length ? (
          <div className="mt-1 flex flex-wrap gap-1">
            {entry.actorRoles.map((role) => (
              <Badge key={role} variant="outline" className="font-mono text-[0.7rem]">
                {role}
              </Badge>
            ))}
          </div>
        ) : null}
      </TableCell>
      <TableCell className="align-top">
        {schoolId ? (
          <IdButton
            id={schoolId}
            label={t("audit.filterSchool")}
            onClick={() => onApply({ ...filters, schoolId })}
          />
        ) : (
          "—"
        )}
      </TableCell>
      <TableCell className="align-top text-sm">
        {targetType ?? "—"}
        {targetId ? (
          <div>
            <IdButton
              id={targetId}
              label={t("audit.filterTarget")}
              onClick={() => onApply({ ...filters, targetId, ...(targetType ? { targetType } : {}) })}
            />
          </div>
        ) : null}
      </TableCell>
    </TableRow>
  );
}

/** A shortened id; the whole id is in the tooltip and the accessible name. Pressing it filters by that id. */
function IdButton({ id, label, onClick }: { id: string; label: string; onClick: () => void }) {
  return (
    <button
      type="button"
      title={id}
      aria-label={`${label}: ${id}`}
      onClick={onClick}
      className={cn(
        "rounded font-mono text-xs underline decoration-dotted underline-offset-2",
        "hover:bg-accent hover:text-accent-foreground focus-visible:outline-2 focus-visible:outline-ring",
      )}
    >
      {shortId(id)}
    </button>
  );
}
