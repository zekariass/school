"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { CheckIcon, ChevronDownIcon, GavelIcon, HandIcon, PencilIcon, PlayIcon, PlusIcon, ScaleIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { DecisionDialog, HoldDialog, HoldRows, StatusBadge, useCategoryLabel, useModuleLabel, useProblemText } from "@/components/governance/parts";
import { EMPTY_POLICY, PolicyDialog } from "@/components/governance/policy-dialog";
import { ChipGroup } from "@/components/moderation/chips";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { fetchCountries, fetchSchools, queryKeys } from "@/lib/console/queries";
import {
  decidePlatformRequest,
  fetchPlatformHolds,
  fetchPlatformPolicies,
  fetchPlatformRequest,
  fetchPlatformRequests,
  GOVERNANCE_GC_MS,
  gk,
  placePlatformHold,
  releasePlatformHold,
  removePolicy,
  setPolicy,
  type HoldFilter,
  type PolicyBody,
} from "@/lib/governance/queries";
import {
  STORED_STATUSES,
  type LegalHold,
  type PlatformDataRequest,
  type ReasonCode,
  type RetentionPolicy,
  type StoredStatus,
} from "@/lib/governance/types";
import { canRemovePolicy, groupPolicies, orderedReasons, platformActions, shortId, type PolicyGroup } from "@/lib/governance/view";
import { useCan } from "./console-context";
import { ErrorNotice, EmptyNotice, LoadMore, LoadingRows } from "./states";
import { SECTION_ICONS } from "./section-icons";
import { useSubmit } from "./use-submit";

/**
 * `/platform/data-governance` (`platform.data_governance.manage`): retention policies at every scope, legal holds on any
 * person or school and the data-subject requests with their approvals and per-module outcomes. A person is named by the
 * start of an id (the API sends no names). Notes and the lists of holds and requests live in memory only (`gcTime` 0),
 * nothing goes into an address, a title, a toast or a log. The API decides again on every call.
 */
export function DataGovernanceConsoleView() {
  const t = useTranslations("console.governance");
  const allowed = useCan(P.dataGovernanceManage);
  if (!allowed) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.dataGovernance} title={t("title")} description={t("subtitle")} />
      <Tabs defaultValue="requests">
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-fit flex-wrap justify-start gap-1">
          <TabsTrigger value="requests" className="min-h-11 px-4">
            {t("tabs.requests")}
          </TabsTrigger>
          <TabsTrigger value="holds" className="min-h-11 px-4">
            {t("tabs.holds")}
          </TabsTrigger>
          <TabsTrigger value="retention" className="min-h-11 px-4">
            {t("tabs.retention")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="requests">
          <RequestsTab />
        </TabsContent>
        <TabsContent value="holds">
          <HoldsTab />
        </TabsContent>
        <TabsContent value="retention">
          <RetentionTab />
        </TabsContent>
      </Tabs>
    </div>
  );
}

/** The first 100 schools as a picker (names), shared by holds and policies. */
function useSchoolPicker() {
  const schools = useQuery({
    queryKey: queryKeys.schools({ picker: true }),
    queryFn: () => fetchSchools({}, undefined, 100),
    gcTime: GOVERNANCE_GC_MS,
  });
  return useMemo(() => (schools.data?.items ?? []).map((s) => ({ id: s.id, name: s.name })), [schools.data]);
}

// --- retention policies ------------------------------------------------------------------------------------------------

function RetentionTab() {
  const t = useTranslations("console.governance.retention");
  const locale = useLocale();
  const problemText = useProblemText();
  const category = useCategoryLabel();
  const schools = useSchoolPicker();
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000, gcTime: GOVERNANCE_GC_MS });
  const query = useQuery({ queryKey: gk.platformPolicies, queryFn: fetchPlatformPolicies, gcTime: GOVERNANCE_GC_MS, retry: false });
  const [editing, setEditing] = useState<{ policy: RetentionPolicy | null } | null>(null);
  const [removing, setRemoving] = useState<RetentionPolicy | null>(null);

  const countryList = (countries.data ?? []).map((c) => ({ code: c.code, name: c.nameI18n[locale] ?? c.nameI18n[Object.keys(c.nameI18n)[0] ?? ""] ?? c.code }));
  const groups = query.data ? groupPolicies(query.data.categories, query.data.policies) : [];

  const save = useSubmit<PolicyBody, unknown>({
    mutationFn: (body) => setPolicy(body),
    invalidate: [[...gk.platformPolicies]],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setEditing(null),
  });
  const remove = useSubmit<RetentionPolicy, unknown>({
    mutationFn: (policy) => removePolicy(policy.id),
    invalidate: [[...gk.platformPolicies]],
    successMessage: t("removed"),
    errorFallback: t("removeFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setRemoving(null),
  });

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="max-w-2xl text-sm text-muted-foreground">{t("intro")}</p>
        <Button className="min-h-11" onClick={() => setEditing({ policy: null })} disabled={!query.data} data-testid="new-policy">
          <PlusIcon aria-hidden className="size-4" />
          {t("new")}
        </Button>
      </div>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.data && !query.data.platformEnabled ? (
        <p role="status" className="rounded-xl bg-muted p-3 text-sm" data-testid="retention-off">
          {t("off")}
        </p>
      ) : null}
      <ul className="flex flex-col gap-3" data-testid="policy-groups">
        {groups.map((group) => (
          <PolicyGroupCard
            key={group.category}
            group={group}
            schools={schools}
            onEdit={(policy) => setEditing({ policy })}
            onRemove={setRemoving}
          />
        ))}
      </ul>
      {editing && query.data ? (
        <PolicyDialog
          editing={!!editing.policy}
          initial={
            editing.policy
              ? {
                  scopeType: editing.policy.scopeType,
                  category: editing.policy.category,
                  days: String(editing.policy.retentionDays),
                  countryCode: editing.policy.countryCode ?? "",
                  schoolId: editing.policy.schoolId ?? "",
                  legallyReviewed: editing.policy.legallyReviewed,
                }
              : EMPTY_POLICY
          }
          categories={query.data.categories}
          countries={countryList}
          schools={schools}
          pending={save.isPending}
          error={save.isError ? problemText(save.error, t("saveFailed")) : null}
          onSubmit={(body) => save.mutate(body)}
          onClose={() => setEditing(null)}
        />
      ) : null}
      {removing ? (
        <ConfirmDialog
          title={t("removeTitle")}
          description={t("removeBody", { category: category(removing.category) })}
          confirmLabel={t("removeConfirm")}
          pending={remove.isPending}
          error={remove.isError ? problemText(remove.error, t("removeFailed")) : null}
          onConfirm={() => remove.mutate(removing)}
          onClose={() => setRemoving(null)}
        />
      ) : null}
    </div>
  );
}

export function PolicyGroupCard({
  group,
  schools,
  onEdit,
  onRemove,
}: {
  group: PolicyGroup;
  schools: readonly { id: string; name: string }[];
  onEdit: (policy: RetentionPolicy) => void;
  onRemove: (policy: RetentionPolicy) => void;
}) {
  const t = useTranslations("console.governance.retention");
  const ta = useTranslations("governance.action");
  const category = useCategoryLabel();
  const moduleName = useModuleLabel();
  const schoolName = (id?: string) => schools.find((s) => s.id === id)?.name ?? (id ? shortId(id) : "");
  const rows: { key: string; scope: string; policy: RetentionPolicy }[] = [
    ...(group.platform ? [{ key: group.platform.id, scope: t("scopePlatform"), policy: group.platform }] : []),
    ...group.countries.map((policy) => ({ key: policy.id, scope: t("scopeCountry", { country: policy.countryCode ?? "" }), policy })),
    ...group.schools.map((policy) => ({ key: policy.id, scope: t("scopeSchool", { school: schoolName(policy.schoolId) }), policy })),
  ];
  return (
    <li className="rounded-2xl border bg-card p-3" data-category={group.category}>
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="text-base font-bold">{category(group.category)}</h3>
        {group.module ? <span className="text-sm text-muted-foreground">{moduleName(group.module)}</span> : null}
        {group.action ? <Badge variant="secondary">{ta(group.action)}</Badge> : null}
      </div>
      {!group.platform ? <p className="mt-2 text-sm text-muted-foreground">{t("noPlatformPolicy")}</p> : null}
      <ul className="mt-2 flex flex-col divide-y">
        {rows.map(({ key, scope, policy }) => (
          <li key={key} className="flex flex-wrap items-center gap-3 py-2">
            <div className="min-w-0 flex-1">
              <p className="font-medium">{scope}</p>
              <p className="text-sm text-muted-foreground">
                {t("period", { days: policy.retentionDays })} {policy.legallyReviewed ? `· ${t("reviewed")}` : `· ${t("notReviewed")}`}
              </p>
            </div>
            <Button variant="outline" size="sm" className="min-h-11" onClick={() => onEdit(policy)}>
              <PencilIcon aria-hidden className="size-4" />
              {t("change")}
            </Button>
            {canRemovePolicy(policy) ? (
              <Button variant="outline" size="sm" className="min-h-11" onClick={() => onRemove(policy)}>
                <Trash2Icon aria-hidden className="size-4" />
                {t("remove")}
              </Button>
            ) : null}
          </li>
        ))}
      </ul>
    </li>
  );
}

// --- legal holds -------------------------------------------------------------------------------------------------------

function HoldsTab() {
  const t = useTranslations("console.governance.holds");
  const formatInstant = useFormatInstant();
  const problemText = useProblemText();
  const schools = useSchoolPicker();
  const [filter, setFilter] = useState<HoldFilter>("ACTIVE");
  const [placing, setPlacing] = useState(false);
  const [lifting, setLifting] = useState<LegalHold | null>(null);
  const query = useInfiniteQuery({
    queryKey: gk.platformHolds(filter),
    queryFn: ({ pageParam }) => fetchPlatformHolds(filter, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    // A hold's note is plain text: nothing stays in memory once the screen is left.
    gcTime: 0,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  const place = useSubmit({
    mutationFn: (body: Parameters<typeof placePlatformHold>[0], key) => placePlatformHold(body, key),
    invalidate: [[...gk.platformHoldsAll], [...gk.platformRequestsAll]],
    successMessage: t("placed"),
    errorFallback: t("placeFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setPlacing(false),
  });
  const lift = useSubmit<LegalHold, unknown>({
    mutationFn: (hold) => releasePlatformHold(hold.id),
    invalidate: [[...gk.platformHoldsAll]],
    successMessage: t("lifted"),
    errorFallback: t("liftFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setLifting(null),
  });

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border bg-card p-3">
        <ChipGroup
          label={t("filter")}
          testId="platform-hold-filter"
          value={filter}
          options={[
            { value: "ACTIVE" as const, label: t("filterActive") },
            { value: "ALL" as const, label: t("filterAll") },
          ]}
          onChange={setFilter}
        />
        <Button className="min-h-11" onClick={() => setPlacing(true)} data-testid="place-hold">
          <GavelIcon aria-hidden className="size-4" />
          {t("place")}
        </Button>
      </div>
      <p className="text-sm text-muted-foreground">{t("intro")}</p>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={GavelIcon}>{t("empty")}</EmptyNotice> : null}
      <HoldRows holds={items} formatInstant={formatInstant} canRelease={() => true} onRelease={setLifting} />
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      {placing ? (
        <HoldDialog
          schoolPicker={schools}
          pending={place.isPending}
          error={place.isError ? problemText(place.error, t("placeFailed")) : null}
          onSubmit={(body) => place.mutate(body)}
          onClose={() => setPlacing(false)}
        />
      ) : null}
      {lifting ? (
        <ConfirmDialog
          title={t("liftTitle")}
          description={t("liftBody")}
          confirmLabel={t("liftConfirm")}
          destructive={false}
          pending={lift.isPending}
          error={lift.isError ? problemText(lift.error, t("liftFailed")) : null}
          onConfirm={() => lift.mutate(lifting)}
          onClose={() => setLifting(null)}
        />
      ) : null}
    </div>
  );
}

// --- data-subject requests ---------------------------------------------------------------------------------------------

function RequestsTab() {
  const t = useTranslations("console.governance.requests");
  const ts = useTranslations("governance.status.stored");
  const [status, setStatus] = useState<StoredStatus | "">("");
  const query = useInfiniteQuery({
    queryKey: gk.platformRequests(status),
    queryFn: ({ pageParam }) => fetchPlatformRequests(status, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    // Who a request is about and who filed it are personal: nothing stays in memory once the screen is left.
    gcTime: 0,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-4">
      <div className="rounded-2xl border bg-card p-3">
        <ChipGroup
          label={t("filter")}
          testId="platform-request-filter"
          value={status}
          options={[{ value: "" as const, label: t("filterAll") }, ...STORED_STATUSES.map((value) => ({ value, label: ts(value) }))]}
          onChange={setStatus}
        />
      </div>
      <p className="text-sm text-muted-foreground">{t("intro")}</p>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={ScaleIcon}>{t("empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="platform-requests">
        {items.map((request) => (
          <PlatformRequestRow key={request.id} request={request} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/**
 * One request, with a "Details" toggle that reads the single request afresh (`gcTime` 0) before a decision: approvals,
 * per-module outcomes with the codes of what was kept. The buttons come from the stored status and the approvals.
 */
export function PlatformRequestRow({ request }: { request: PlatformDataRequest }) {
  const t = useTranslations("console.governance.requests");
  const formatInstant = useFormatInstant();
  const [open, setOpen] = useState(false);
  const panelId = `request-${request.id}`;
  return (
    <li className="rounded-2xl border bg-card p-3" data-testid="platform-request" data-status={request.status}>
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-semibold">{t(`type.${request.type}`)}</span>
        <code className="text-sm text-muted-foreground">{shortId(request.id)}</code>
        <StatusBadge kind="stored" status={request.status} />
        <span className="text-sm text-muted-foreground">{t(`actingAs.${request.actingAs}`)}</span>
        <Button
          variant="ghost"
          size="sm"
          className="ms-auto min-h-11"
          aria-expanded={open}
          aria-controls={panelId}
          onClick={() => setOpen((v) => !v)}
          data-testid="request-details"
        >
          <ChevronDownIcon aria-hidden className={open ? "size-4 rotate-180" : "size-4"} />
          {t("details")}
        </Button>
      </div>
      <p className="mt-1 text-sm text-muted-foreground">
        {t("subject", { id: shortId(request.subjectUserId) })} · {t("requester", { id: shortId(request.requestedBy) })} ·{" "}
        {t("filedOn", { when: formatInstant(request.createdAt) })}
      </p>
      {open ? (
        <div id={panelId}>
          <RequestDetail requestId={request.id} />
        </div>
      ) : null}
    </li>
  );
}

function RequestDetail({ requestId }: { requestId: string }) {
  const t = useTranslations("console.governance.requests");
  const tr = useTranslations("governance.reason");
  const to = useTranslations("governance.outcome");
  const tk = useTranslations("governance.retained");
  const formatInstant = useFormatInstant();
  const problemText = useProblemText();
  const moduleLabel = useModuleLabel();
  const schools = useSchoolPicker();
  const [deciding, setDeciding] = useState<"APPROVE" | "REFUSE" | "RESUME" | null>(null);
  const query = useQuery({
    queryKey: gk.platformRequest(requestId),
    queryFn: () => fetchPlatformRequest(requestId),
    gcTime: 0,
    retry: false,
  });
  const decide = useSubmit<{ decision: "APPROVE" | "REFUSE" | "RESUME"; reasonCode?: ReasonCode }, unknown>({
    mutationFn: (vars) => decidePlatformRequest(requestId, vars.decision, vars.reasonCode),
    invalidate: [[...gk.platformRequestsAll], [...gk.platformRequest(requestId)]],
    successMessage: t("decided"),
    errorFallback: t("decideFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setDeciding(null),
  });
  if (query.isPending) return <LoadingRows rows={2} />;
  if (query.isError) return <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />;
  const request = query.data;
  const actions = platformActions(request);
  const schoolName = (id: string) => schools.find((s) => s.id === id)?.name ?? shortId(id);

  return (
    <div className="mt-3 flex flex-col gap-3 border-t pt-3" data-testid="request-detail">
      <dl className="grid gap-x-6 gap-y-1 text-sm sm:grid-cols-2">
        <Item label={t("attempts")} value={String(request.attempts)} />
        <Item label={t("downloads")} value={String(request.downloadCount)} />
        {request.expiresAt ? <Item label={t("expires")} value={formatInstant(request.expiresAt)} /> : null}
        {request.completedAt ? <Item label={t("finished")} value={formatInstant(request.completedAt)} /> : null}
        {request.refusalCode ? <Item label={t("refusal")} value={tr(request.refusalCode)} /> : null}
      </dl>
      <section aria-label={t("approvals")}>
        <h4 className="text-sm font-bold">{t("approvals")}</h4>
        {request.approvals.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("noApprovals")}</p>
        ) : (
          <ul className="mt-1 flex flex-col gap-1 text-sm" data-testid="request-approvals">
            {request.approvals.map((approval, i) => (
              <li key={approval.schoolId ?? `platform-${i}`} className="flex flex-wrap items-center gap-2">
                <span className="font-medium">{approval.schoolId ? schoolName(approval.schoolId) : t("platform")}</span>
                <Badge variant={approval.decision === "REFUSED" ? "destructive" : approval.decision === "APPROVED" ? "default" : "secondary"}>
                  {t(`decision.${approval.decision}`)}
                </Badge>
                {approval.reasonCode ? <span className="text-muted-foreground">{tr(approval.reasonCode)}</span> : null}
                {approval.decidedAt ? <span className="text-muted-foreground">{formatInstant(approval.decidedAt)}</span> : null}
              </li>
            ))}
          </ul>
        )}
      </section>
      <section aria-label={t("outcomes")}>
        <h4 className="text-sm font-bold">{t("outcomes")}</h4>
        {request.outcomes.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("noOutcomes")}</p>
        ) : (
          <ul className="mt-1 flex flex-col gap-1 text-sm" data-testid="request-outcomes">
            {request.outcomes.map((outcome) => (
              <li key={outcome.module} className="flex flex-wrap items-center gap-2">
                <span className="font-medium">{moduleLabel(outcome.module)}</span>
                <Badge variant={outcome.outcome === "FAILED" ? "destructive" : "secondary"}>{to(outcome.outcome)}</Badge>
                {orderedReasons(outcome.retainedReasons).map((reason) => (
                  <span key={reason} className="rounded-full bg-muted px-2 py-0.5 text-xs font-semibold">
                    {tk(reason)}
                  </span>
                ))}
              </li>
            ))}
          </ul>
        )}
      </section>
      {actions.approve || actions.refuse || actions.resume ? (
        <div className="flex flex-wrap gap-2">
          {actions.approve ? (
            <Button className="min-h-11" onClick={() => setDeciding("APPROVE")} data-testid="platform-approve">
              <CheckIcon aria-hidden className="size-4" />
              {t("approve")}
            </Button>
          ) : null}
          {actions.resume ? (
            <Button className="min-h-11" onClick={() => setDeciding("RESUME")} data-testid="platform-resume">
              <PlayIcon aria-hidden className="size-4" />
              {t("resume")}
            </Button>
          ) : null}
          {actions.refuse ? (
            <Button variant="outline" className="min-h-11" onClick={() => setDeciding("REFUSE")} data-testid="platform-refuse">
              <HandIcon aria-hidden className="size-4" />
              {t("refuse")}
            </Button>
          ) : null}
        </div>
      ) : null}
      {deciding ? (
        <DecisionDialog
          decision={deciding}
          pending={decide.isPending}
          error={decide.isError ? problemText(decide.error, t("decideFailed")) : null}
          onSubmit={(reasonCode) => decide.mutate({ decision: deciding, reasonCode })}
          onClose={() => setDeciding(null)}
        />
      ) : null}
    </div>
  );
}

function Item({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex gap-2">
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="font-medium">{value}</dd>
    </div>
  );
}
