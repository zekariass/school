"use client";

import { useQuery } from "@tanstack/react-query";
import { ScrollTextIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { ensureOk, unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { billingSettings, isChanged, parseSettingText, valueToText, type SettingSpec } from "@/lib/console/billing-settings";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { fetchDefinitions, fetchSettingOverrides, queryKeys, type Definitions, type ScopeRef } from "@/lib/console/queries";
import { useCan } from "./console-context";
import { ProblemNotice } from "./problem-notice";
import { ScopePicker, type ScopeType } from "./scope-picker";
import { EmptyNotice, ErrorNotice, LoadingRows } from "./states";
import { useSubmit } from "./use-submit";

type Definition = Definitions["settings"][number];

/** The setting keys that have words of their own (the rest show the definition's key and the API's description). */
const NAME_KEYS = {
  "tutor_listing.trial_days": "settings.names.tutor_listing__trial_days",
  "tutor_listing.grace_days": "settings.names.tutor_listing__grace_days",
  "tutor_listing.renewal_reminder_days": "settings.names.tutor_listing__renewal_reminder_days",
  "tutor_listing.grace_reminder_days": "settings.names.tutor_listing__grace_reminder_days",
  "tutor_listing.invoice_valid_days": "settings.names.tutor_listing__invoice_valid_days",
  "tutor_directory.search_per_hour": "settings.names.tutor_directory__search_per_hour",
  "tutor_directory.search_per_day": "settings.names.tutor_directory__search_per_day",
  "tutor_directory.profile_reads_per_hour": "settings.names.tutor_directory__profile_reads_per_hour",
} as const;

/**
 * The trial, the grace, the reminders, the invoice's validity and the search limits of the tutor directory: the numeric
 * settings `tutor_listing.*` and `tutor_directory.*` through the platform settings API, at platform or country scope (a
 * country's value wins). Each shows its floor and ceiling (read from the setting's definition), what it inherits, and Save
 * only for a changed value, Reset only for a value this scope set.
 */
export function ListingSettingsTab() {
  const t = useTranslations("console.billing");
  const canSettings = useCan(P.settingsManage);
  const canAudit = useCan(P.auditRead);
  const [scope, setScope] = useState<ScopeRef | null>({ type: "PLATFORM" });
  const allowed: ScopeType[] = ["PLATFORM", "COUNTRY"];
  if (!canSettings) return <EmptyNotice icon={ScrollTextIcon}>{t("settings.noAccess")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-4">
      <p className="text-sm text-muted-foreground">{t("settings.intro")}</p>
      <ScopePicker allowed={allowed} onChange={setScope} />
      {scope ? <SettingsList scope={scope} /> : <p className="text-muted-foreground">{t("settings.pickCountry")}</p>}
      {canAudit ? (
        <Link href="/platform/audit-log?action=setting." className="inline-flex min-h-11 w-fit items-center gap-2 text-sm font-semibold text-primary underline-offset-4 hover:underline">
          <ScrollTextIcon className="size-4" aria-hidden />
          {t("settings.auditLink")}
        </Link>
      ) : null}
    </div>
  );
}

function SettingsList({ scope }: { scope: ScopeRef }) {
  const t = useTranslations("console.billing");
  const definitions = useQuery({ queryKey: queryKeys.definitions, queryFn: fetchDefinitions, staleTime: 600_000 });
  const overrides = useQuery({ queryKey: queryKeys.settingOverrides(scope), queryFn: () => fetchSettingOverrides(scope), gcTime: 60_000 });
  // At country scope the platform's value is what the country inherits.
  const platform = useQuery({
    queryKey: queryKeys.settingOverrides({ type: "PLATFORM" }),
    queryFn: () => fetchSettingOverrides({ type: "PLATFORM" }),
    gcTime: 60_000,
    enabled: scope.type === "COUNTRY",
  });

  if (definitions.isPending || overrides.isPending || (scope.type === "COUNTRY" && platform.isPending)) return <LoadingRows rows={4} />;
  if (definitions.isError || overrides.isError || platform.isError) {
    return (
      <ErrorNotice
        message={errorMessage(definitions.error ?? overrides.error ?? platform.error, t("loadFailed"))}
        onRetry={() => {
          void definitions.refetch();
          void overrides.refetch();
          void platform.refetch();
        }}
      />
    );
  }
  const own = new Map(overrides.data.map((o) => [o.key, o.value]));
  const inherited = new Map((scope.type === "COUNTRY" ? (platform.data ?? []) : []).map((o) => [o.key, o.value]));
  const rows = billingSettings(definitions.data.settings).filter(({ definition }) => definition.allowedScopes.includes(scope.type));
  if (rows.length === 0) return <EmptyNotice icon={ScrollTextIcon}>{t("settings.empty")}</EmptyNotice>;

  return (
    <ul className="flex flex-col gap-3" data-testid="billing-settings">
      {rows.map(({ definition, spec }) => (
        <SettingCard
          // Remount when the scope changes so a draft never leaks into another scope.
          key={`${definition.key}:${JSON.stringify(scope)}`}
          scope={scope}
          definition={definition}
          spec={spec}
          overridden={own.has(definition.key)}
          value={own.has(definition.key) ? own.get(definition.key) : inherited.has(definition.key) ? inherited.get(definition.key) : definition.defaultValue}
          inheritedFrom={own.has(definition.key) ? null : inherited.has(definition.key) ? "PLATFORM" : "DEFAULT"}
        />
      ))}
    </ul>
  );
}

/** "From 0 to 90 days" / "Up to 5 values, each from 1 to 60". The numbers are the definition's. */
function useRangeText() {
  const t = useTranslations("console.billing");
  return (spec: SettingSpec) => {
    if (spec.kind === "integer") {
      if (spec.min !== undefined && spec.max !== undefined) return t("settings.range", { min: spec.min, max: spec.max });
      if (spec.max !== undefined) return t("settings.atMost", { max: spec.max });
      return spec.min !== undefined ? t("settings.atLeast", { min: spec.min }) : "";
    }
    const count = spec.maxItems !== undefined ? t("settings.listMax", { max: spec.maxItems }) : "";
    const each =
      spec.min !== undefined && spec.max !== undefined
        ? t("settings.listEach", { min: spec.min, max: spec.max })
        : spec.max !== undefined
          ? t("settings.listEachMax", { max: spec.max })
          : spec.min !== undefined
            ? t("settings.listEachMin", { min: spec.min })
            : "";
    return count && each ? t("settings.listRange", { count, each }) : count || each;
  };
}

function SettingCard({
  scope,
  definition,
  spec,
  overridden,
  value,
  inheritedFrom,
}: {
  scope: ScopeRef;
  definition: Definition;
  spec: SettingSpec;
  overridden: boolean;
  value: unknown;
  inheritedFrom: "PLATFORM" | "DEFAULT" | null;
}) {
  const t = useTranslations("console.billing");
  const rangeText = useRangeText();
  const stored = valueToText(spec, value);
  const [draft, setDraft] = useState<string | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const text = draft ?? stored;
  const dirty = draft !== null && isChanged(spec, draft, value);
  const nameKey = definition.key in NAME_KEYS ? NAME_KEYS[definition.key as keyof typeof NAME_KEYS] : null;
  const inputId = `billing-setting-${definition.key}`;
  const hintId = `${inputId}-hint`;

  const save = useSubmit({
    mutationFn: async (next: number | number[]) =>
      unwrap(await getBrowserApi().PUT("/api/v1/platform/settings", { body: { key: definition.key, scope, value: next } })),
    invalidate: [queryKeys.settingOverrides(scope)],
    successMessage: t("settings.saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setDraft(null),
  });
  const reset = useSubmit({
    mutationFn: async () =>
      ensureOk(
        await getBrowserApi().DELETE("/api/v1/platform/settings", {
          params: { query: { key: definition.key, scopeType: scope.type, countryCode: scope.countryCode, organizationId: scope.organizationId, schoolId: scope.schoolId } },
        }),
      ),
    invalidate: [queryKeys.settingOverrides(scope)],
    successMessage: t("settings.resetDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setDraft(null),
  });

  function submit() {
    const parsed = parseSettingText(spec, text);
    if (!parsed.ok) {
      setProblem(t(`settings.problems.${parsed.problem}`, { range: rangeText(spec) }));
      return;
    }
    setProblem(null);
    save.mutate(parsed.value);
  }
  const serverError = save.isError ? save.error : reset.isError ? reset.error : null;

  return (
    <li className="flex flex-col gap-3 rounded-3xl border bg-card p-4" data-testid="billing-setting" data-key={definition.key}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <label htmlFor={inputId} className="text-base font-extrabold">
            {nameKey ? t(nameKey) : definition.key}
          </label>
          <p className="font-mono text-xs break-all text-muted-foreground">{definition.key}</p>
          {definition.description ? <p className="mt-1 text-sm text-muted-foreground">{definition.description}</p> : null}
        </div>
        <Badge variant={overridden ? "secondary" : "outline"}>{overridden ? t("settings.set") : inheritedFrom === "PLATFORM" ? t("settings.inheritsPlatform") : t("settings.inheritsDefault")}</Badge>
      </div>
      <div className="flex flex-wrap items-start gap-3">
        <div className="min-w-56 flex-1">
          <Input
            id={inputId}
            inputMode={spec.kind === "integer" ? "numeric" : "text"}
            autoComplete="off"
            value={text}
            aria-describedby={hintId}
            aria-invalid={problem ? true : undefined}
            onChange={(e) => {
              setDraft(e.target.value);
              setProblem(null);
            }}
          />
        </div>
        <div className="flex gap-2">
          {dirty ? (
            <Button className="min-h-11" onClick={submit} disabled={save.isPending}>
              {save.isPending ? t("saving") : t("save")}
            </Button>
          ) : null}
          {overridden ? (
            <Button variant="outline" className="min-h-11" onClick={() => reset.mutate(undefined)} disabled={reset.isPending}>
              {t("settings.reset")}
            </Button>
          ) : null}
        </div>
      </div>
      <p id={hintId} className="text-sm text-muted-foreground" data-testid="billing-setting-range">
        {rangeText(spec)}
        {spec.kind === "integerList" ? <span className="block">{t("settings.listHint")}</span> : null}
      </p>
      <p className="text-xs text-muted-foreground">{t("settings.default", { value: valueToText(spec, definition.defaultValue) || t("settings.none") })}</p>
      {problem ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problem}
        </p>
      ) : null}
      {serverError ? <ProblemNotice error={serverError} fallback={t("saveFailed")} /> : null}
    </li>
  );
}
