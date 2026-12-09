"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { CheckIcon, ClockIcon, GavelIcon, HandIcon, ScaleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { DecisionDialog, HoldDialog, HoldRows, StatusBadge, useCategoryLabel, useProblemText } from "@/components/governance/parts";
import { ChipGroup } from "@/components/moderation/chips";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { errorMessage } from "@/lib/console/errors";
import {
  decideSchoolRequest,
  fetchSchoolHolds,
  fetchSchoolPolicies,
  fetchSchoolRequests,
  GOVERNANCE_GC_MS,
  gk,
  placeSchoolHold,
  releaseSchoolHold,
  type HoldFilter,
  type RequestFilter,
} from "@/lib/governance/queries";
import type { LegalHold, ReasonCode, SchoolDataRequest, SchoolRetentionPolicy } from "@/lib/governance/types";
import { schoolCanDecide, shortId } from "@/lib/governance/view";
import { SP } from "@/lib/school/access";

/**
 * "Data governance" of one school (`school.data_governance.manage`): its effective retention periods (read only: the
 * platform sets them), its legal holds (on itself or on a person who holds a record in it) and the erasure requests that
 * need its approval. The API sends ids and codes, no names: rows show the start of an id. Notes and reasons live in
 * memory only (`gcTime` 0 for the lists), never in an address, a title, a toast or a log.
 */
export function DataGovernanceView() {
  const t = useTranslations("school.governance");
  return (
    <RequirePermission anyOf={[SP.dataGovernance]}>
      <div className={pageContainerClass("wide")}>
        <PageHeader icon={ScaleIcon} title={t("title")} description={t("subtitle")} />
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
    </RequirePermission>
  );
}

// --- retention ---------------------------------------------------------------------------------------------------------

function RetentionTab() {
  const t = useTranslations("school.governance.retention");
  const { school } = useSchool();
  const query = useQuery({
    queryKey: gk.schoolPolicies(school.id),
    queryFn: () => fetchSchoolPolicies(school.id),
    gcTime: GOVERNANCE_GC_MS,
    retry: false,
  });
  return (
    <div className="flex flex-col gap-4">
      <p className="text-sm text-muted-foreground">{t("intro")}</p>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.data ? (
        <>
          {!query.data.enabled ? (
            <p role="status" className="rounded-xl bg-muted p-3 text-sm" data-testid="retention-off">
              {t("off")}
            </p>
          ) : null}
          <PolicyList policies={query.data.policies} />
        </>
      ) : null}
    </div>
  );
}

/** The effective policy of each category: the period, the action and where it comes from, or "never purged". */
export function PolicyList({ policies }: { policies: readonly SchoolRetentionPolicy[] }) {
  const t = useTranslations("school.governance.retention");
  const category = useCategoryLabel();
  return (
    <ul className="flex flex-col gap-2" data-testid="school-policies">
      {policies.map((policy) => (
        <li key={policy.category} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3" data-category={policy.category}>
          <div className="min-w-0 flex-1">
            <p className="font-semibold">{category(policy.category)}</p>
            <p className="mt-1 flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
              {policy.retentionDays === undefined ? (
                <span>{t("never")}</span>
              ) : (
                <>
                  <span>{t("period", { days: policy.retentionDays })}</span>
                  {policy.action ? <span>{t(`action.${policy.action}`)}</span> : null}
                  {policy.source ? <span>{t(`source.${policy.source}`)}</span> : null}
                </>
              )}
            </p>
          </div>
          {policy.retentionDays !== undefined && !policy.legallyReviewed ? <Badge variant="secondary">{t("notReviewed")}</Badge> : null}
        </li>
      ))}
    </ul>
  );
}

// --- legal holds -------------------------------------------------------------------------------------------------------

function HoldsTab() {
  const t = useTranslations("school.governance.holds");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const problemText = useProblemText();
  const [filter, setFilter] = useState<HoldFilter>("ACTIVE");
  const [placing, setPlacing] = useState(false);
  const [lifting, setLifting] = useState<LegalHold | null>(null);

  const query = useInfiniteQuery({
    queryKey: gk.schoolHolds(school.id, filter),
    queryFn: ({ pageParam }) => fetchSchoolHolds(school.id, filter, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    // A hold's note is plain text a school wrote: nothing stays in memory once the screen is left.
    gcTime: 0,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  const place = useSubmit({
    mutationFn: (body: Parameters<typeof placeSchoolHold>[1], key) => placeSchoolHold(school.id, body, key),
    invalidate: [[...gk.schoolHoldsAll(school.id)], [...gk.schoolRequestsAll(school.id)]],
    successMessage: t("placed"),
    errorFallback: t("placeFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setPlacing(false),
  });
  const lift = useSubmit<LegalHold, unknown>({
    mutationFn: (hold) => releaseSchoolHold(school.id, hold.id),
    invalidate: [[...gk.schoolHoldsAll(school.id)]],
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
          testId="school-hold-filter"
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
      <HoldRows holds={items} formatInstant={formatInstant} canRelease={(hold) => hold.placedBySchoolId === school.id} onRelease={setLifting} />
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      {placing ? (
        <HoldDialog
          fixedSchool={school.id}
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

// --- erasure requests --------------------------------------------------------------------------------------------------

function RequestsTab() {
  const t = useTranslations("school.governance.requests");
  const { school } = useSchool();
  const [filter, setFilter] = useState<RequestFilter>("PENDING");
  const query = useInfiniteQuery({
    queryKey: gk.schoolRequests(school.id, filter),
    queryFn: ({ pageParam }) => fetchSchoolRequests(school.id, filter, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    // Who asked is personal: nothing stays in memory once the screen is left.
    gcTime: 0,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-4">
      <div className="rounded-2xl border bg-card p-3">
        <ChipGroup
          label={t("filter")}
          testId="school-request-filter"
          value={filter}
          options={[
            { value: "PENDING" as const, label: t("filterPending") },
            { value: "ALL" as const, label: t("filterAll") },
          ]}
          onChange={setFilter}
        />
      </div>
      <p className="text-sm text-muted-foreground">{t("intro")}</p>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={ClockIcon}>{filter === "PENDING" ? t("emptyPending") : t("empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="school-requests">
        {items.map((request) => (
          <SchoolRequestRow key={request.id} request={request} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** One erasure request: who filed (by the start of an id), for whom it was filed, the public status, this school's decision. */
export function SchoolRequestRow({ request, schoolId }: { request: SchoolDataRequest; schoolId?: string }) {
  const t = useTranslations("school.governance.requests");
  const tr = useTranslations("governance.reason");
  const school = useSchool();
  const id = schoolId ?? school.school.id;
  const formatInstant = useFormatInstant(school.school.timezone);
  const problemText = useProblemText();
  const [deciding, setDeciding] = useState<"APPROVE" | "REFUSE" | null>(null);

  const decide = useSubmit<{ decision: "APPROVE" | "REFUSE"; reasonCode?: ReasonCode }, unknown>({
    mutationFn: (vars) => decideSchoolRequest(id, request.id, vars.decision, vars.reasonCode),
    invalidate: [[...gk.schoolRequestsAll(id)]],
    successMessage: t("decided"),
    errorFallback: t("decideFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setDeciding(null),
  });

  return (
    <li className="flex flex-col gap-2 rounded-2xl border bg-card p-3" data-testid="school-request" data-decision={request.decision}>
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-semibold">{t("erasure")}</span>
        <code className="text-sm text-muted-foreground">{shortId(request.id)}</code>
        <StatusBadge kind="public" status={request.status} />
        <Badge variant={request.decision === "REFUSED" ? "destructive" : request.decision === "APPROVED" ? "default" : "secondary"}>
          {t(`decision.${request.decision}`)}
        </Badge>
      </div>
      <p className="text-sm text-muted-foreground">
        {request.subjectName ? t("aboutNamed", { name: request.subjectName, id: shortId(request.subjectUserId) }) : t("about", { id: shortId(request.subjectUserId) })} · {t("filedBy", { who: t(`actingAs.${request.actingAs}`), id: shortId(request.requestedBy) })} · {t("filedOn", { when: formatInstant(request.createdAt) })}
        {request.decidedAt ? ` · ${t("decidedOn", { when: formatInstant(request.decidedAt) })}` : ""}
      </p>
      {request.reasonCode ? <p className="text-sm">{t("because", { reason: tr(request.reasonCode) })}</p> : null}
      {schoolCanDecide(request) ? (
        <div className="flex flex-wrap gap-2">
          <Button className="min-h-11" onClick={() => setDeciding("APPROVE")} data-testid="school-approve">
            <CheckIcon aria-hidden className="size-4" />
            {t("approve")}
          </Button>
          <Button variant="outline" className="min-h-11" onClick={() => setDeciding("REFUSE")} data-testid="school-refuse">
            <HandIcon aria-hidden className="size-4" />
            {t("refuse")}
          </Button>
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
    </li>
  );
}
