"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { CalculatorIcon, CircleDollarSignIcon, ScrollTextIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { ChipGroup } from "@/components/moderation/chips";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Link } from "@/i18n/navigation";
import { ensureOk, unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage } from "@/lib/console/errors";
import { MEDIA_FORMATS, fetchPriceFloor, type MediaFormat, type PriceFloorPreview, type PriceFloorQuery } from "@/lib/console/marketplace";
import {
  durationsOf,
  effectiveValue,
  fxCurrencyOf,
  groupSettings,
  isChanged,
  nameKeyOf,
  parseSettingText,
  valueToText,
  type GroupId,
  type MarketSpec,
  type SettingRow,
} from "@/lib/console/marketplace-settings";
import { bpsToPercent, formatMicro } from "@/lib/console/marketplace-report";
import { P } from "@/lib/console/permissions";
import { fetchDefinitions, fetchSettingOverrides, queryKeys, type ScopeRef } from "@/lib/console/queries";
import { formatMoney } from "@/lib/fees/money";
import { useCan } from "./console-context";
import { FormField } from "./form-field";
import { CountrySelect, MarketplaceFrame } from "./marketplace-parts";
import { ProblemNotice } from "./problem-notice";
import { ScopePicker, type ScopeType } from "./scope-picker";
import { ErrorNotice, LoadingRows } from "./states";
import { useSubmit } from "./use-submit";

/** The keys this screen has words for (`console.marketplace.settings.names.*`); any other key shows itself and the API's description. */
const NAMED_KEYS = [
  "tutoring.commission_enabled",
  "tutoring.commission_bps",
  "classroom.cost.video_per_minute_micro_usd",
  "classroom.cost.audio_per_minute_micro_usd",
  "classroom.cost.safety_factor_pct",
  "classroom.cost.currency",
  "classroom.cost.included_minutes_video",
  "classroom.cost.included_minutes_audio",
  "tutor_listing.mode",
  "tutor_listing.trial_days",
  "tutor_listing.grace_days",
  "tutor_listing.renewal_reminder_days",
  "tutor_listing.grace_reminder_days",
  "tutor_listing.invoice_valid_days",
  "tutoring.payout_min_minor",
  "tutoring.payout_second_approval_minor",
  "tutoring.refund_second_approval_minor",
  "tutoring.earnings_hold_days",
  "tutoring.settlement_wait_hours",
  "tutoring.processing_cost_bps",
  "tutoring.cancel_free_hours",
  "tutoring.min_tutor_presence_pct",
  "tutoring.durations",
  "tutoring.hold_minutes",
  "tutoring.holds_per_hour",
  "tutoring.max_live_holds",
  "tutoring.group_max_learners",
  "tutoring.group_max_sessions",
  "tutoring.enabled",
  "tutoring.payments_enabled",
  "tutoring.home_enabled",
  "tutoring.group_classes_enabled",
  "tutoring.reviews_enabled",
] as const;
type NamedKey = (typeof NAMED_KEYS)[number];
const isNamed = (key: string): key is NamedKey => (NAMED_KEYS as readonly string[]).includes(key);

/**
 * `/platform/marketplace/settings`: the marketplace's settings through the platform settings API, at platform or country scope (a
 * country's value wins), in sections: commission and the price floor, directory and listing, money and payouts, lessons, switches.
 * Each card shows its floor and ceiling (the definition's), what the scope inherits and from where, and Save only for a changed value,
 * Reset only for a value this scope set. Money needs `platform.tutoring.finance`, switches `platform.tutoring.manage`: the API's
 * refusal is shown on the card. Renewal of a listing is manual and never automatic: a fixed statement, not a setting.
 */
export function MarketplaceSettingsView() {
  const t = useTranslations("console.marketplace");
  const canAudit = useCan(P.auditRead);
  const [scope, setScope] = useState<ScopeRef | null>({ type: "PLATFORM" });
  const allowed: ScopeType[] = ["PLATFORM", "COUNTRY"];
  return (
    <MarketplaceFrame page="settings" size="narrow" title={t("settings.title")} description={t("settings.subtitle")}>
      <p className="text-sm text-muted-foreground">{t("settings.intro")}</p>
      <ScopePicker allowed={allowed} onChange={setScope} />
      {scope ? <SettingGroups scope={scope} /> : <p className="text-muted-foreground">{t("settings.pickCountry")}</p>}
      {canAudit ? (
        <Link href="/platform/audit-log?action=setting." className="inline-flex min-h-11 w-fit items-center gap-2 text-sm font-semibold text-primary underline-offset-4 hover:underline">
          <ScrollTextIcon className="size-4" aria-hidden />
          {t("settings.auditLink")}
        </Link>
      ) : null}
    </MarketplaceFrame>
  );
}

export function SettingGroups({ scope }: { scope: ScopeRef }) {
  const t = useTranslations("console.marketplace");
  const canBilling = useCan(P.billingManage);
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
  const own = new Map(overrides.data.map((o) => [o.key, o.value as unknown]));
  const inherited = new Map((scope.type === "COUNTRY" ? (platform.data ?? []) : []).map((o) => [o.key, o.value as unknown]));
  const all = definitions.data.settings;
  const effective = (key: string) => {
    const definition = all.find((d) => d.key === key);
    return definition ? effectiveValue(key, own, inherited, definition.defaultValue).value : undefined;
  };
  const groups = groupSettings(all, scope.type);
  const groupMax = effective("tutoring.group_max_learners");
  const maxLearners = typeof groupMax === "number" ? groupMax : undefined;

  return (
    <div className="flex flex-col gap-8" data-testid="marketplace-settings">
      {groups.map((group) => (
        <section key={group.id} aria-labelledby={`market-group-${group.id}`} className="flex flex-col gap-3" data-testid={`market-group-${group.id}`}>
          <div>
            <h2 id={`market-group-${group.id}`} className="text-xl font-bold">
              {t(`settings.groups.${group.id}.title`)}
            </h2>
            <p className="text-sm text-muted-foreground">{t(`settings.groups.${group.id}.body`)}</p>
          </div>
          {group.id === "listing" ? (
            <div className="flex flex-col gap-2 rounded-2xl border bg-accent/40 p-4" data-testid="market-renewal-statement">
              <p className="font-semibold">{t("settings.renewalStatement")}</p>
              <p className="text-sm text-muted-foreground">{t("settings.renewalBody")}</p>
              {canBilling ? (
                <Link href="/platform/billing" className="inline-flex min-h-11 w-fit items-center gap-2 text-sm font-semibold text-primary underline-offset-4 hover:underline">
                  <CircleDollarSignIcon className="size-4" aria-hidden />
                  {t("settings.pricesLink")}
                </Link>
              ) : null}
            </div>
          ) : null}
          {group.rows.length === 0 ? <p className="text-sm text-muted-foreground">{t("settings.groupEmpty")}</p> : null}
          <ul className="flex flex-col gap-3">
            {group.rows.map((row) => {
              const { value, from } = effectiveValue(row.definition.key, own, inherited, row.definition.defaultValue);
              return (
                <MarketSettingCard
                  // Remount when the scope changes so a draft never leaks into another scope.
                  key={`${row.definition.key}:${JSON.stringify(scope)}`}
                  scope={scope}
                  row={row}
                  group={group.id}
                  value={value}
                  from={from}
                />
              );
            })}
          </ul>
          {group.id === "commission" ? (
            <PriceFloorSample key={JSON.stringify(scope)} scope={scope} durations={durationsOf(effective("tutoring.durations"))} maxLearners={maxLearners} />
          ) : null}
        </section>
      ))}
    </div>
  );
}

/** The sentence of a setting's bounds, from its definition. */
function useBoundsText() {
  const tb = useTranslations("console.billing.settings");
  const t = useTranslations("console.marketplace.settings");
  return (spec: MarketSpec): string => {
    switch (spec.kind) {
      case "integer":
        if (spec.min !== undefined && spec.max !== undefined) return tb("range", { min: spec.min, max: spec.max });
        if (spec.max !== undefined) return tb("atMost", { max: spec.max });
        return spec.min !== undefined ? tb("atLeast", { min: spec.min }) : "";
      case "integerList": {
        const count = spec.maxItems !== undefined ? tb("listMax", { max: spec.maxItems }) : "";
        const each =
          spec.min !== undefined && spec.max !== undefined
            ? tb("listEach", { min: spec.min, max: spec.max })
            : spec.max !== undefined
              ? tb("listEachMax", { max: spec.max })
              : spec.min !== undefined
                ? tb("listEachMin", { min: spec.min })
                : "";
        return count && each ? tb("listRange", { count, each }) : count || each;
      }
      case "decimal": {
        const range = spec.min !== undefined && spec.max !== undefined ? t("decimalRange", { min: spec.min, max: spec.max }) : t("decimal");
        return spec.nullable ? `${range} ${t("emptyIsUnset")}` : range;
      }
      case "code":
        return spec.pattern ? t("patternHint", { pattern: spec.pattern }) : "";
      default:
        return "";
    }
  };
}

function MarketSettingCard({ scope, row, group, value, from }: { scope: ScopeRef; row: SettingRow; group: GroupId; value: unknown; from: "OWN" | "PLATFORM" | "DEFAULT" }) {
  const t = useTranslations("console.marketplace.settings");
  const tb = useTranslations("console.billing.settings");
  const tc = useTranslations("console");
  const bounds = useBoundsText();
  const { definition, spec } = row;
  const stored = valueToText(spec, value);
  const [draft, setDraft] = useState<string | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const text = draft ?? stored;
  const dirty = draft !== null && isChanged(spec, draft, value);
  const overridden = from === "OWN";
  const fx = fxCurrencyOf(definition.key);
  const title = fx ? t("fxName", { currency: fx }) : isNamed(definition.key) ? t(`names.${nameKeyOf(definition.key)}` as Parameters<typeof t>[0]) : definition.key;
  const inputId = `market-setting-${definition.key}`;
  const hintId = `${inputId}-hint`;
  const choiceText = useChoiceText();

  const save = useSubmit({
    mutationFn: async (next: unknown) => unwrap(await getBrowserApi().PUT("/api/v1/platform/settings", { body: { key: definition.key, scope, value: next } })),
    invalidate: [queryKeys.settingOverrides(scope)],
    successMessage: tb("saved"),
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
    successMessage: tb("resetDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setDraft(null),
  });

  function submit() {
    const parsed = parseSettingText(spec, text);
    if (!parsed.ok) {
      setProblem(t(`problems.${parsed.problem}`, { range: bounds(spec) || "-" }));
      return;
    }
    setProblem(null);
    save.mutate(parsed.value);
  }
  const serverError = save.isError ? save.error : reset.isError ? reset.error : null;
  const options = spec.kind === "boolean" ? ["true", "false"] : spec.kind === "choice" ? spec.options : null;
  const defaultText = valueToText(spec, definition.defaultValue);

  return (
    <li className="flex flex-col gap-3 rounded-3xl border bg-card p-4" data-testid="market-setting" data-key={definition.key} data-group={group}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <label htmlFor={inputId} className="text-base font-extrabold">
            {title}
          </label>
          <p className="font-mono text-xs break-all text-muted-foreground">{definition.key}</p>
          {definition.description ? <p className="mt-1 text-sm text-muted-foreground">{definition.description}</p> : null}
        </div>
        <Badge variant={overridden ? "secondary" : "outline"} data-testid="market-setting-source">
          {overridden ? tb("set") : from === "PLATFORM" ? tb("inheritsPlatform") : tb("inheritsDefault")}
        </Badge>
      </div>
      <div className="flex flex-wrap items-start gap-3">
        <div className="min-w-56 flex-1">
          {options ? (
            <Select
              value={text === "" ? undefined : text}
              onValueChange={(next) => {
                setDraft(next);
                setProblem(null);
              }}
            >
              <SelectTrigger id={inputId} className="w-full" aria-describedby={hintId} aria-invalid={problem ? true : undefined}>
                <SelectValue placeholder={t("notSet")} />
              </SelectTrigger>
              <SelectContent>
                {options.map((option) => (
                  <SelectItem key={option} value={option}>
                    {choiceText(definition.key, option)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          ) : (
            <Input
              id={inputId}
              inputMode={spec.kind === "integer" ? "numeric" : spec.kind === "decimal" ? "decimal" : "text"}
              autoComplete="off"
              value={text}
              placeholder={spec.kind === "decimal" && spec.nullable ? t("notSet") : undefined}
              aria-describedby={hintId}
              aria-invalid={problem ? true : undefined}
              onChange={(e) => {
                setDraft(e.target.value);
                setProblem(null);
              }}
            />
          )}
        </div>
        <div className="flex gap-2">
          {dirty ? (
            <Button className="min-h-11" onClick={submit} disabled={save.isPending}>
              {save.isPending ? tc("saving") : tc("save")}
            </Button>
          ) : null}
          {overridden ? (
            <Button variant="outline" className="min-h-11" onClick={() => reset.mutate(undefined)} disabled={reset.isPending}>
              {tb("reset")}
            </Button>
          ) : null}
        </div>
      </div>
      <p id={hintId} className="text-sm text-muted-foreground" data-testid="market-setting-bounds">
        {bounds(spec)}
        {spec.kind === "integerList" ? <span className="block">{tb("listHint")}</span> : null}
      </p>
      <p className="text-xs text-muted-foreground">{tb("default", { value: (options ? (defaultText ? choiceText(definition.key, defaultText) : "") : defaultText) || t("notSet") })}</p>
      {problem ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problem}
        </p>
      ) : null}
      {serverError ? <ProblemNotice error={serverError} fallback={t("saveFailed")} /> : null}
    </li>
  );
}

/** The words of a choice: on/off for a switch, the listing's modes, else the API's own code. */
function useChoiceText() {
  const t = useTranslations("console.marketplace.settings");
  return (key: string, option: string): string => {
    if (option === "true") return t("on");
    if (option === "false") return t("off");
    if (key === "tutor_listing.mode" && (option === "FREE" || option === "PAID")) return t(`modes.${option}`);
    return option;
  };
}

/**
 * The lowest price a tutor may set for a lesson, as the API works it out from the settings above (the provider's rate, the safety
 * factor, the exchange rate and the commission), for a country, a media, a length and a number of paying learners. Asked for on a
 * button press; nothing typed here is stored.
 */
export function PriceFloorSample({ scope, durations, maxLearners }: { scope: ScopeRef; durations: number[]; maxLearners?: number }) {
  const t = useTranslations("console.marketplace.floor");
  const [countryPick, setCountryPick] = useState("");
  const country = scope.type === "COUNTRY" ? (scope.countryCode ?? "") : countryPick;
  const [media, setMedia] = useState<MediaFormat>("VIDEO");
  const [minutes, setMinutes] = useState<number | undefined>(durations[0]);
  const [learners, setLearners] = useState("1");
  const [shown, setShown] = useState(false);
  const learnerCount = /^\d{1,3}$/.test(learners.trim()) ? Number(learners.trim()) : NaN;
  const learnersOk = Number.isInteger(learnerCount) && learnerCount >= 1 && (maxLearners === undefined || learnerCount <= maxLearners);
  const chosenMinutes = minutes !== undefined && durations.includes(minutes) ? minutes : durations[0];
  const sample = useMutation({ gcTime: 0, mutationFn: (query: PriceFloorQuery) => fetchPriceFloor(query) });

  return (
    <div className="flex flex-col gap-4 rounded-3xl border border-dashed bg-card p-4" data-testid="price-floor">
      <div>
        <h3 className="text-lg font-bold">{t("title")}</h3>
        <p className="text-sm text-muted-foreground">{t("intro")}</p>
      </div>
      <form
        noValidate
        className="flex flex-col gap-4"
        onSubmit={(event) => {
          event.preventDefault();
          setShown(true);
          if (!country || !learnersOk || chosenMinutes === undefined) return;
          sample.mutate({ countryCode: country, mediaFormat: media, minutes: chosenMinutes, payingLearners: learnerCount });
        }}
      >
        <div className="flex flex-wrap items-start gap-4">
          {scope.type === "COUNTRY" ? null : <CountrySelect value={countryPick} onChange={setCountryPick} label={t("country")} testId="price-floor-country" />}
          <FormField label={t("minutes")} className="min-w-40" error={shown && durations.length === 0 ? t("noDurations") : null}>
            {(props) => (
              <Select value={chosenMinutes === undefined ? undefined : String(chosenMinutes)} onValueChange={(next) => setMinutes(Number(next))}>
                <SelectTrigger {...props} className="w-full">
                  <SelectValue placeholder={t("minutes")} />
                </SelectTrigger>
                <SelectContent>
                  {durations.map((d) => (
                    <SelectItem key={d} value={String(d)}>
                      {t("minutesValue", { minutes: d })}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            )}
          </FormField>
          <FormField
            label={t("learners")}
            hint={maxLearners !== undefined ? t("learnersHint", { max: maxLearners }) : undefined}
            error={shown && !learnersOk ? t("learnersInvalid") : null}
            className="min-w-40"
          >
            {(props) => <Input {...props} inputMode="numeric" autoComplete="off" value={learners} onChange={(e) => setLearners(e.target.value)} />}
          </FormField>
        </div>
        <ChipGroup<MediaFormat> label={t("media")} testId="price-floor-media" value={media} options={MEDIA_FORMATS.map((value) => ({ value, label: t(`mediaFormat.${value}`) }))} onChange={setMedia} />
        {shown && !country ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {t("countryRequired")}
          </p>
        ) : null}
        <div>
          <Button type="submit" variant="outline" className="min-h-11" disabled={sample.isPending}>
            <CalculatorIcon aria-hidden />
            {t("calculate")}
          </Button>
        </div>
      </form>
      {sample.isError ? <ProblemNotice error={sample.error} fallback={t("failed")} /> : null}
      {sample.data ? <FloorResult preview={sample.data} /> : null}
    </div>
  );
}

/** The floor in the country's currency, or why there is none, and the inputs it was worked out from. */
export function FloorResult({ preview }: { preview: PriceFloorPreview }) {
  const t = useTranslations("console.marketplace.floor");
  const locale = useLocale();
  const reason = preview.unavailableReason;
  const knownReason = reason === "COMMISSION_OFF" || reason === "FX_RATE_MISSING" || reason === "UNREACHABLE" ? reason : null;
  return (
    <div className="flex flex-col gap-3" data-testid="price-floor-result" role="status">
      {preview.floorMinor !== undefined && preview.floorMinor !== null && preview.currencyCode ? (
        <p className="text-lg font-bold" data-testid="price-floor-amount">
          {t("floor", { amount: formatMoney(preview.floorMinor, preview.currencyCode, locale, preview.minorUnits) })}
        </p>
      ) : (
        <p className="font-semibold" data-testid="price-floor-unavailable">
          {knownReason ? t(`unavailable.${knownReason}`) : t("unavailable.other", { code: reason ?? "-" })}
        </p>
      )}
      <dl className="grid gap-1 text-sm sm:grid-cols-2">
        <Line label={t("rate")}>{formatMicro(preview.ratePerMinuteMicro, preview.costCurrency, locale)}</Line>
        <Line label={t("safety")}>{t("percent", { value: preview.safetyFactorPct ?? 0 })}</Line>
        <Line label={t("commission")}>{preview.commissionEnabled ? t("percent", { value: bpsToPercent(preview.commissionBps) }) : t("commissionOff")}</Line>
        <Line label={t("exchangeRate")}>
          {preview.exchangeRate !== undefined && preview.exchangeRate !== null
            ? t("rateValue", { rate: preview.exchangeRate, currency: preview.currencyCode ?? "", cost: preview.costCurrency ?? "" })
            : t("noRate")}
        </Line>
        <Line label={t("cost")}>{formatMicro(preview.costMicro, preview.costCurrency, locale)}</Line>
        <Line label={t("inputs")}>{t("inputsValue", { minutes: preview.minutes ?? 0, learners: preview.payingLearners ?? 1, media: preview.mediaFormat ? t(`mediaFormat.${preview.mediaFormat}`) : "" })}</Line>
      </dl>
    </div>
  );
}

function Line({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="flex flex-wrap gap-x-1">
      <dt className="text-muted-foreground">{label}:</dt>
      <dd className="font-medium tabular-nums">{children}</dd>
    </div>
  );
}
