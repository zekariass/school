"use client";

import { useQuery } from "@tanstack/react-query";
import { InfoIcon, ShieldCheckIcon, TriangleAlertIcon, UserMinusIcon, UserPlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { useFormatInstant } from "@/components/calendar-preference";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { ensureOk, unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage } from "@/lib/console/errors";
import { SP } from "@/lib/school/access";
import { fetchLeadCapability, fetchLeads, leadKeys, leadNotice, LEADS_GC_MS, type LeadNotice, type SafeguardingLead } from "@/lib/school/leads";
import { fetchStaff, sk } from "@/lib/school/queries";
import { useDebounced } from "@/lib/school/use-debounced";
import { ConfirmDialog } from "./confirm-dialog";
import { SelectField } from "./fields";
import { FormDialog } from "./form-dialog";
import { PageHeader, pageContainerClass } from "./page-header";
import { RequirePermission } from "./require-permission";
import { useSchool } from "./school-context";
import { StudentAvatar } from "./student-avatar";

/**
 * The school's safeguarding leads: who they are, designate one (an active member of staff, the principal may be one) and
 * remove one. Without a lead the school can never switch on student messaging or student contributions (decision 3 of the
 * safeguarding rules). The API decides every case (it refuses a person who is not active staff and the removal of the last
 * lead while student features are on): its sentences are shown as they are.
 */
export function SafeguardingLeadsView() {
  const t = useTranslations("school.leads");
  const { school } = useSchool();
  const formatInstant = useFormatInstant();
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<SafeguardingLead | null>(null);
  const leads = useQuery({ queryKey: leadKeys.list(school.id), queryFn: () => fetchLeads(school.id), gcTime: LEADS_GC_MS });
  // The notice needs `school.settings.manage`; a person who may only manage staff simply does not get it.
  const capability = useQuery({
    queryKey: leadKeys.capability(school.id),
    queryFn: () => fetchLeadCapability(school.id),
    gcTime: LEADS_GC_MS,
    retry: false,
  });
  const rows = leads.data ?? [];

  const remove = useSubmit({
    mutationFn: async (userId: string) =>
      ensureOk(
        await getBrowserApi().DELETE("/api/v1/schools/{schoolId}/safeguarding/leads/{userId}", {
          params: { path: { schoolId: school.id, userId } },
        }),
      ),
    invalidate: [leadKeys.list(school.id), leadKeys.capability(school.id)],
    successMessage: t("removed"),
    errorFallback: t("removeFailed"),
    toastOnError: false,
    onSuccess: () => setRemoving(null),
  });

  return (
    <RequirePermission anyOf={[SP.staff]}>
      <div className={pageContainerClass("narrow")}>
        <PageHeader
          icon={ShieldCheckIcon}
          title={t("title")}
          description={t("subtitle")}
          actions={
            <Button onClick={() => setAdding(true)}>
              <UserPlusIcon className="size-4" aria-hidden />
              {t("add")}
            </Button>
          }
        />
        {capability.data ? <LeadNoticeCard notice={leadNotice(capability.data)} /> : null}
        {leads.isPending ? (
          <LoadingRows rows={2} />
        ) : leads.isError ? (
          <ErrorNotice message={errorMessage(leads.error, t("loadFailed"))} onRetry={() => void leads.refetch()} />
        ) : rows.length === 0 ? (
          <EmptyNotice icon={ShieldCheckIcon}>{t("empty")}</EmptyNotice>
        ) : (
          <ul className="flex flex-col gap-2" aria-label={t("listLabel")}>
            {rows.map((lead) => (
              <li key={lead.userId} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3">
                <StudentAvatar id={lead.userId ?? ""} name={lead.displayName ?? ""} size={44} />
                <span className="min-w-0 flex-1">
                  <span className="block truncate font-semibold">{lead.displayName}</span>
                  {lead.since ? <span className="block text-sm text-muted-foreground">{t("since", { date: formatInstant(lead.since) })}</span> : null}
                </span>
                <Button
                  size="sm"
                  variant="outline"
                  onClick={() => {
                    remove.reset();
                    setRemoving(lead);
                  }}
                >
                  <UserMinusIcon className="size-4" aria-hidden />
                  {t("remove")}
                </Button>
              </li>
            ))}
          </ul>
        )}
        <p className="flex items-start gap-2 text-sm text-muted-foreground">
          <InfoIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          {t("privacyNote")}
        </p>
        {adding ? <DesignateDialog current={rows} onClose={() => setAdding(false)} /> : null}
        {removing ? (
          <ConfirmDialog
            title={t("removeTitle", { name: removing.displayName ?? "" })}
            description={t("removeBody")}
            confirmLabel={t("removeConfirm")}
            pending={remove.isPending}
            error={remove.isError ? errorMessage(remove.error, t("removeFailed")) : null}
            onConfirm={() => removing.userId && remove.mutate(removing.userId)}
            onClose={() => setRemoving(null)}
          />
        ) : null}
      </div>
    </RequirePermission>
  );
}

function LeadNoticeCard({ notice }: { notice: LeadNotice }) {
  const t = useTranslations("school.leads.notice");
  if (notice === "ok") return null;
  const warn = notice === "featuresWithoutLead" || notice === "noLead";
  const Icon = warn ? TriangleAlertIcon : InfoIcon;
  return (
    <p
      role="status"
      className={
        warn
          ? "flex items-start gap-2 rounded-2xl border border-warning/40 bg-warning/10 p-3 text-sm font-medium text-foreground"
          : "flex items-start gap-2 rounded-2xl bg-accent p-3 text-sm font-medium text-accent-foreground"
      }
    >
      <Icon aria-hidden className="mt-0.5 size-4 shrink-0" />
      {t(notice)}
    </p>
  );
}

function DesignateDialog({ current, onClose }: { current: readonly SafeguardingLead[]; onClose: () => void }) {
  const t = useTranslations("school.leads.addDialog");
  const { school } = useSchool();
  const [search, setSearch] = useState("");
  const [userId, setUserId] = useState("");
  const [localError, setLocalError] = useState<string | null>(null);
  const q = useDebounced(search.trim());
  const staff = useQuery({
    queryKey: sk.staffList(school.id, { picker: true, leads: true, q }),
    queryFn: () => fetchStaff(school.id, { status: "ACTIVE", q }, undefined, 50),
    staleTime: 30_000,
    gcTime: LEADS_GC_MS,
  });
  const already = new Set(current.map((lead) => lead.userId));
  const candidates = (staff.data?.items ?? []).filter((s) => !already.has(s.userId));

  const designate = useSubmit({
    mutationFn: async () =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/safeguarding/leads", {
          params: { path: { schoolId: school.id } },
          body: { userId },
        }),
      ),
    invalidate: [leadKeys.list(school.id), leadKeys.capability(school.id)],
    successMessage: t("done"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: onClose,
  });

  return (
    <FormDialog
      icon={ShieldCheckIcon}
      title={t("title")}
      description={t("description")}
      submitLabel={t("submit")}
      pending={designate.isPending}
      error={localError ?? (designate.isError ? errorMessage(designate.error, t("failed")) : null)}
      onSubmit={() => {
        if (!userId) return setLocalError(t("choose"));
        setLocalError(null);
        designate.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("search")}>
        {(props) => <Input {...props} type="search" value={search} onChange={(e) => setSearch(e.target.value)} />}
      </FormField>
      <SelectField
        label={t("person")}
        value={userId}
        onChange={setUserId}
        placeholder={staff.isPending ? t("loading") : t("placeholder")}
        options={candidates.map((s) => ({ value: s.userId, label: s.jobTitle ? `${s.displayName} · ${s.jobTitle}` : s.displayName }))}
        hint={staff.data && candidates.length === 0 ? t("none") : undefined}
      />
    </FormDialog>
  );
}
