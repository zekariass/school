"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { BadgePercentIcon, CircleDollarSignIcon, HistoryIcon, PlusIcon, TagsIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { useDisplayPlace } from "@/components/display-context";
import { FormDialog } from "@/components/school/form-dialog";
import { ToneBadge } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";
import { useMutation } from "@tanstack/react-query";
import {
  BILLING_GC_MS,
  BILLING_PERIODS,
  bk,
  buildPriceRequest,
  canRetire,
  createPlanPrice,
  currencyDigitsOf,
  digitsFor,
  displayState,
  fetchBillingPlans,
  fetchPlanPrices,
  groupPrices,
  retireInstant,
  retirePlanPrice,
  tutorPlans,
  updateBillingPlan,
  type BillingPlan,
  type CountryPrices,
  type CurrencyDigits,
  type PlanPrice,
  type PriceFormProblem,
  type PriceKind,
} from "@/lib/console/billing";
import { errorMessage } from "@/lib/console/errors";
import { fetchCountries, queryKeys, type Country } from "@/lib/console/queries";
import { formatMoney, parseMoney } from "@/lib/fees/money";
import { FormField } from "./form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "./states";
import { useSubmit } from "./use-submit";

/** Where the time of a price starts being read when the place is unknown (never the browser's zone). */
const FALLBACK_ZONE = "UTC";

function useCountryName() {
  const locale = useLocale();
  return (country: Country | undefined, code: string) => country?.nameI18n[locale] ?? country?.nameI18n.en ?? code;
}

/**
 * The tutor plans and their prices per country. A price is a version that is added, scheduled, retired or lowered by a promotion; nothing
 * is edited or deleted, so what was charged stays in the history. A country without a standard price in force says so: its tutors cannot
 * subscribe (a trial included).
 */
export function PricesTab() {
  const t = useTranslations("console.billing");
  const plans = useQuery({ queryKey: bk.plans, queryFn: fetchBillingPlans, gcTime: BILLING_GC_MS, retry: false });
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000 });

  if (plans.isPending || countries.isPending) return <LoadingRows rows={3} />;
  if (plans.isError || countries.isError) {
    return (
      <ErrorNotice
        message={errorMessage(plans.error ?? countries.error, t("loadFailed"))}
        onRetry={() => {
          void plans.refetch();
          void countries.refetch();
        }}
      />
    );
  }
  const own = tutorPlans(plans.data);
  if (own.length === 0) return <EmptyNotice icon={TagsIcon}>{t("plans.empty")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-8">
      {own.map((plan) => (
        <PlanSection key={plan.code} plan={plan} countries={countries.data} />
      ))}
    </div>
  );
}

function PlanSection({ plan, countries }: { plan: BillingPlan; countries: Country[] }) {
  const t = useTranslations("console.billing");
  const prices = useQuery({ queryKey: bk.prices(plan.code), queryFn: () => fetchPlanPrices(plan.code), gcTime: BILLING_GC_MS, retry: false });
  const digits = currencyDigitsOf(countries);
  const groups = prices.data ? groupPrices(prices.data.prices, countries.map((c) => c.code)) : [];

  return (
    <section aria-labelledby={`plan-${plan.code}`} className="flex flex-col gap-4" data-testid="billing-plan">
      <PlanCard plan={plan} />
      <h3 id={`plan-${plan.code}`} className="text-lg font-extrabold">
        {t("prices.title")}
      </h3>
      <p className="text-sm text-muted-foreground">{t("prices.intro")}</p>
      {prices.isPending ? <LoadingRows rows={3} /> : null}
      {prices.isError ? <ErrorNotice message={errorMessage(prices.error, t("loadFailed"))} onRetry={() => void prices.refetch()} /> : null}
      {prices.isSuccess ? (
        <ul className="flex flex-col gap-3" data-testid="billing-countries">
          {groups.map((group) => (
            <CountryCard key={group.countryCode} planCode={plan.code} group={group} countries={countries} digits={digits} />
          ))}
        </ul>
      ) : null}
    </section>
  );
}

/** The plan's billing period and whether it can be bought. Save shows only for a changed value. */
function PlanCard({ plan }: { plan: BillingPlan }) {
  const t = useTranslations("console.billing");
  const [period, setPeriod] = useState<string>(plan.billingPeriod ?? "MONTHLY");
  const [active, setActive] = useState(plan.active);
  const changed = period !== (plan.billingPeriod ?? "MONTHLY") || active !== plan.active;
  const save = useSubmit({
    mutationFn: async () =>
      updateBillingPlan(plan.code, {
        ...(period !== plan.billingPeriod ? { billingPeriod: period as (typeof BILLING_PERIODS)[number] } : {}),
        ...(active !== plan.active ? { active } : {}),
      }),
    invalidate: [bk.plans],
    successMessage: t("plans.saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
  });
  return (
    <div className="flex flex-col gap-4 rounded-3xl border bg-card p-4" data-testid="billing-plan-card">
      <div className="flex flex-wrap items-center gap-3">
        <span aria-hidden className="grid size-11 place-items-center rounded-2xl bg-accent">
          <CircleDollarSignIcon className="size-6 text-primary" />
        </span>
        <div className="min-w-0 flex-1">
          <h2 className="text-xl font-extrabold">{plan.name}</h2>
          <p className="font-mono text-xs text-muted-foreground">{plan.code}</p>
        </div>
        <ToneBadge tone={plan.active ? "good" : "neutral"}>{plan.active ? t("plans.active") : t("plans.inactive")}</ToneBadge>
      </div>
      <div className="flex flex-wrap items-end gap-4">
        <FormField label={t("plans.period")} className="min-w-56">
          {(props) => (
            <Select value={period} onValueChange={setPeriod}>
              <SelectTrigger {...props} className="w-full">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {BILLING_PERIODS.map((p) => (
                  <SelectItem key={p} value={p}>
                    {t(`period.${p}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>
        <div className="flex min-h-11 items-center gap-3">
          <Switch id={`plan-active-${plan.code}`} checked={active} onCheckedChange={setActive} />
          <label htmlFor={`plan-active-${plan.code}`} className="text-sm font-medium">
            {t("plans.canBeBought")}
          </label>
        </div>
        {changed ? (
          <Button className="min-h-11" onClick={() => save.mutate(undefined)} disabled={save.isPending}>
            {save.isPending ? t("saving") : t("save")}
          </Button>
        ) : null}
      </div>
      <p className="text-sm text-muted-foreground">{active ? t("plans.activeHint") : t("plans.inactiveHint")}</p>
      {save.isError ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {errorMessage(save.error, t("saveFailed"))}
        </p>
      ) : null}
    </div>
  );
}

function CountryCard({ planCode, group, countries, digits }: { planCode: string; group: CountryPrices; countries: Country[]; digits: CurrencyDigits }) {
  const t = useTranslations("console.billing");
  const locale = useLocale();
  const countryName = useCountryName();
  const formatInstant = useFormatInstant();
  const country = countries.find((c) => c.code === group.countryCode);
  const [dialog, setDialog] = useState<{ kind: PriceKind } | { retire: PlanPrice } | null>(null);
  const [showHistory, setShowHistory] = useState(false);
  const money = (price: PlanPrice) => formatMoney(price.amountMinor ?? 0, price.currencyCode, locale, digitsFor(digits, price.currencyCode));
  const name = countryName(country, group.countryCode);

  return (
    <li className="flex flex-col gap-3 rounded-3xl border bg-card p-4" data-testid="billing-country" data-country={group.countryCode} data-can-subscribe={group.canSubscribe}>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="min-w-0">
          <h4 className="text-base font-extrabold">{name}</h4>
          <p className="text-sm text-muted-foreground">
            {group.countryCode}
            {country ? ` · ${country.currency.code}` : ""}
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          {country && group.standard ? (
            <Button variant="outline" className="min-h-11" onClick={() => setDialog({ kind: "STANDARD" })}>
              <PlusIcon className="size-4" aria-hidden />
              {t("prices.change")}
            </Button>
          ) : null}
          {country && group.standard ? (
            <Button variant="outline" className="min-h-11" onClick={() => setDialog({ kind: "PROMOTION" })}>
              <BadgePercentIcon className="size-4" aria-hidden />
              {t("prices.addPromotion")}
            </Button>
          ) : null}
        </div>
      </div>

      {group.standard ? (
        <div className="flex flex-col gap-2" data-testid="billing-current">
          <PriceRow price={group.standard} label={t("prices.standard")} money={money(group.standard)} onRetire={() => setDialog({ retire: group.standard! })} formatInstant={formatInstant} />
          {group.promotion ? (
            <PriceRow price={group.promotion} label={t("prices.promotion")} money={money(group.promotion)} onRetire={() => setDialog({ retire: group.promotion! })} formatInstant={formatInstant} />
          ) : null}
        </div>
      ) : (
        <EmptyNotice
          icon={TagsIcon}
          action={
            country ? (
              <Button className="min-h-11" onClick={() => setDialog({ kind: "STANDARD" })}>
                {t("prices.set")}
              </Button>
            ) : undefined
          }
        >
          {t("prices.none")}
        </EmptyNotice>
      )}

      {group.scheduled.length > 0 ? (
        <div className="flex flex-col gap-2" data-testid="billing-scheduled">
          <p className="text-sm font-semibold">{t("prices.scheduled")}</p>
          {group.scheduled.map((price) => (
            <PriceRow
              key={price.id}
              price={price}
              label={price.kind === "PROMOTION" ? t("prices.promotion") : t("prices.standard")}
              money={money(price)}
              onRetire={() => setDialog({ retire: price })}
              formatInstant={formatInstant}
            />
          ))}
        </div>
      ) : null}

      {group.history.length > 0 ? (
        <div className="flex flex-col gap-2">
          <Button variant="ghost" className="min-h-11 w-fit" aria-expanded={showHistory} onClick={() => setShowHistory((v) => !v)}>
            <HistoryIcon className="size-4" aria-hidden />
            {showHistory ? t("prices.hideHistory") : t("prices.showHistory", { count: group.history.length })}
          </Button>
          {showHistory ? (
            <div className="flex flex-col gap-2" data-testid="billing-history">
              {group.history.map((price) => (
                <PriceRow
                  key={price.id}
                  price={price}
                  label={price.kind === "PROMOTION" ? t("prices.promotion") : t("prices.standard")}
                  money={money(price)}
                  formatInstant={formatInstant}
                />
              ))}
            </div>
          ) : null}
        </div>
      ) : null}

      {dialog && "kind" in dialog && country ? (
        <PriceDialog planCode={planCode} kind={dialog.kind} country={country} countryName={name} digits={digitsFor(digits, country.currency.code)} onClose={() => setDialog(null)} />
      ) : null}
      {dialog && "retire" in dialog ? <RetireDialog planCode={planCode} price={dialog.retire} money={money(dialog.retire)} onClose={() => setDialog(null)} /> : null}
    </li>
  );
}

function PriceRow({
  price,
  label,
  money,
  onRetire,
  formatInstant,
}: {
  price: PlanPrice;
  label: string;
  money: string;
  onRetire?: () => void;
  formatInstant: (instant: string) => string;
}) {
  const t = useTranslations("console.billing");
  return (
    <div className="flex flex-wrap items-center gap-3 rounded-2xl bg-muted/50 p-3" data-testid="billing-price" data-state={price.state} data-kind={price.kind}>
      <div className="min-w-0 flex-1">
        <p className="flex flex-wrap items-center gap-2">
          <span className="text-lg font-extrabold" data-testid="billing-price-amount">
            {money}
          </span>
          <ToneBadge tone={displayState(price) === "CURRENT" ? "good" : displayState(price) === "RETIRED" ? "bad" : "neutral"}>{t(`state.${displayState(price)}`)}</ToneBadge>
          <span className="text-sm text-muted-foreground">{label}</span>
        </p>
        <p className="text-sm text-muted-foreground">
          {t("prices.from", { when: formatInstant(price.effectiveFrom) })}
          {price.effectiveUntil ? ` · ${t("prices.until", { when: formatInstant(price.effectiveUntil) })}` : ""}
          {price.retiredAt ? ` · ${t("prices.retiredAt", { when: formatInstant(price.retiredAt) })}` : ""}
        </p>
      </div>
      {onRetire && canRetire(price) ? (
        <Button variant="outline" className="min-h-11" onClick={onRetire}>
          {t("prices.retire")}
        </Button>
      ) : null}
    </div>
  );
}

const PROBLEM_KEYS = {
  amountInvalid: "form.problems.amountInvalid",
  amountZero: "form.problems.amountZero",
  effectiveInvalid: "form.problems.effectiveInvalid",
  effectivePast: "form.problems.effectivePast",
  untilRequired: "form.problems.untilRequired",
  untilInvalid: "form.problems.untilInvalid",
  untilBeforeStart: "form.problems.untilBeforeStart",
} as const satisfies Record<PriceFormProblem, string>;

/**
 * A new price version: a standard price (a change of the price, from a date) or a promotion (lower, with an end). The amount is typed in
 * the currency's own decimals and sent as whole minor units; the dates are picked in the display zone and shown with it. The API decides
 * everything else (order against other prices, a promotion above the price, overlaps) and its sentence is shown.
 */
function PriceDialog({
  planCode,
  kind: initialKind,
  country,
  countryName,
  digits,
  onClose,
}: {
  planCode: string;
  kind: PriceKind;
  country: Country;
  countryName: string;
  digits: number;
  onClose: () => void;
}) {
  const t = useTranslations("console.billing");
  const locale = useLocale();
  const zone = useDisplayPlace()?.timeZone ?? FALLBACK_ZONE;
  const [kind, setKind] = useState<PriceKind>(initialKind);
  const [amount, setAmount] = useState("");
  const [from, setFrom] = useState("");
  const [until, setUntil] = useState("");
  const [problems, setProblems] = useState<Partial<Record<"amount" | "effectiveFrom" | "effectiveUntil", PriceFormProblem>>>({});
  const create = useSubmit({
    mutationFn: async (body: Parameters<typeof createPlanPrice>[1], key) => createPlanPrice(planCode, body, key),
    invalidate: [bk.prices(planCode)],
    successMessage: t("prices.saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: onClose,
  });

  function submit() {
    const result = buildPriceRequest({ kind, countryCode: country.code, currencyCode: country.currency.code, amount, effectiveFrom: from, effectiveUntil: until }, digits, zone, new Date());
    setProblems(result.ok ? {} : result.problems);
    if (result.ok) create.mutate(result.body);
  }
  // What will be saved, as the person will read it: a typo of the decimal mark shows here before anything is sent.
  const typed = parseMoney(amount, country.currency.code, digits);
  const amountHint =
    typed !== null && typed > 0
      ? t("form.preview", { amount: formatMoney(typed, country.currency.code, locale, digits) })
      : t("form.amountHint", { decimals: digits });
  const problemText = (key: "amount" | "effectiveFrom" | "effectiveUntil") => (problems[key] ? t(PROBLEM_KEYS[problems[key]!]) : null);

  return (
    <FormDialog
      icon={kind === "PROMOTION" ? BadgePercentIcon : CircleDollarSignIcon}
      title={kind === "PROMOTION" ? t("form.promotionTitle", { country: countryName }) : t("form.standardTitle", { country: countryName })}
      description={kind === "PROMOTION" ? t("form.promotionDescription") : t("form.standardDescription")}
      submitLabel={t("form.submit")}
      pending={create.isPending}
      error={create.isError ? errorMessage(create.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t("form.kind")}>
        {(props) => (
          <Select value={kind} onValueChange={(v) => setKind(v as PriceKind)}>
            <SelectTrigger {...props} className="w-full">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="STANDARD">{t("kind.STANDARD")}</SelectItem>
              <SelectItem value="PROMOTION">{t("kind.PROMOTION")}</SelectItem>
            </SelectContent>
          </Select>
        )}
      </FormField>
      <FormField label={t("form.amount", { currency: country.currency.code })} hint={amountHint} error={problemText("amount")}>
        {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={amount} onChange={(e) => setAmount(e.target.value)} />}
      </FormField>
      <FormField label={t("form.effectiveFrom")} hint={t("form.zoneNote", { zone })} error={problemText("effectiveFrom")}>
        {(props) => <Input {...props} type="datetime-local" value={from} onChange={(e) => setFrom(e.target.value)} />}
      </FormField>
      {kind === "PROMOTION" ? (
        <FormField label={t("form.effectiveUntil")} error={problemText("effectiveUntil")}>
          {(props) => <Input {...props} type="datetime-local" value={until} onChange={(e) => setUntil(e.target.value)} />}
        </FormField>
      ) : null}
    </FormDialog>
  );
}

/** Stops offering a price from a date (blank: now). An invoice already issued stays payable at its price. */
function RetireDialog({ planCode, price, money, onClose }: { planCode: string; price: PlanPrice; money: string; onClose: () => void }) {
  const t = useTranslations("console.billing");
  const zone = useDisplayPlace()?.timeZone ?? FALLBACK_ZONE;
  const queryClient = useQueryClient();
  const [at, setAt] = useState("");
  const [problem, setProblem] = useState<"effectiveInvalid" | "effectivePast" | null>(null);
  const retire = useMutation({
    gcTime: 0,
    mutationFn: async (effectiveAt: string | undefined) => retirePlanPrice(planCode, price.id, effectiveAt),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: bk.prices(planCode) });
      onClose();
    },
  });
  const scheduled = price.state === "SCHEDULED";
  function submit() {
    const result = retireInstant(at, zone, new Date());
    setProblem(result.ok ? null : result.problem);
    // The API does not take a retirement before the price's own start: a price that has not started is withdrawn at its start.
    if (result.ok) retire.mutate(result.at ?? (scheduled ? price.effectiveFrom : undefined));
  }
  return (
    <FormDialog
      title={t("retire.title")}
      description={`${t(scheduled ? "retire.descriptionScheduled" : "retire.description", { amount: money })}${
        price.kind === "STANDARD" && !scheduled ? ` ${t("retire.warnStandard")}` : ""
      }`}
      submitLabel={t("retire.submit")}
      pending={retire.isPending}
      error={retire.isError ? errorMessage(retire.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t(scheduled ? "retire.atScheduled" : "retire.at")} hint={t("form.zoneNote", { zone })} error={problem ? t(PROBLEM_KEYS[problem]) : null}>
        {(props) => <Input {...props} type="datetime-local" value={at} onChange={(e) => setAt(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}
