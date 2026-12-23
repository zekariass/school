"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LayersIcon, PlusIcon, TagsIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { useDisplayPlace } from "@/components/display-context";
import { FormDialog } from "@/components/school/form-dialog";
import { ToneBadge } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { BILLING_GC_MS, bk, canRetire, createPlanPrice, currencyDigitsOf, digitsFor, fetchBillingPlans, fetchPlanPrices, retireInstant, retirePlanPrice, type BillingPlan, type PlanPrice } from "@/lib/console/billing";
import { errorMessage } from "@/lib/console/errors";
import { fetchCountries, queryKeys, type Country } from "@/lib/console/queries";
import { buildTiers, percentText, scheduleStart, SCHOOL_PRICING_MODES, schoolPlans, tierRange, tierStarts, type SchoolPricingMode, type StartProblem, type TierRow } from "@/lib/console/school-billing";
import { formatMoney, parseMoney } from "@/lib/fees/money";
import { FormField } from "./form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "./states";
import { useSubmit } from "./use-submit";

const STATE_TONE: Record<string, "good" | "neutral"> = { CURRENT: "good", SCHEDULED: "neutral" };

/** Where the time of a price is read and shown when the place is unknown (never the browser's zone). */
const FALLBACK_ZONE = "UTC";

/**
 * The prices of the school plans by size (M31): per plan, the versions per country with their pricing mode and tiers (size bands with
 * a yearly price and a discount, or per-student tiers with a volume discount). A version is added (from now or from a later date,
 * picked in the display zone) or retired, never edited; a school is charged what is in force when its invoice is issued.
 */
export function SchoolPricesTab() {
  const t = useTranslations("console.schoolBilling");
  const plans = useQuery({ queryKey: bk.plans, queryFn: fetchBillingPlans, gcTime: BILLING_GC_MS, retry: false });
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000 });
  if (plans.isPending || countries.isPending) return <LoadingRows rows={3} />;
  if (plans.isError || countries.isError) {
    return <ErrorNotice message={errorMessage(plans.error ?? countries.error, t("loadFailed"))} onRetry={() => void plans.refetch()} />;
  }
  const own = schoolPlans(plans.data);
  if (own.length === 0) return <EmptyNotice icon={TagsIcon}>{t("prices.noPlans")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-8" data-testid="school-prices">
      <p className="text-sm text-muted-foreground">{t("prices.intro")}</p>
      {own.map((plan) => (
        <SchoolPlanSection key={plan.code} plan={plan} countries={countries.data} />
      ))}
    </div>
  );
}

function SchoolPlanSection({ plan, countries }: { plan: BillingPlan; countries: Country[] }) {
  const t = useTranslations("console.schoolBilling");
  const locale = useLocale();
  const [adding, setAdding] = useState(false);
  const [retiring, setRetiring] = useState<PlanPrice | null>(null);
  const prices = useQuery({ queryKey: bk.prices(plan.code), queryFn: () => fetchPlanPrices(plan.code), gcTime: BILLING_GC_MS, retry: false });
  const digits = currencyDigitsOf(countries);
  const visible = (prices.data?.prices ?? []).filter((p) => p.state === "CURRENT" || p.state === "SCHEDULED");
  return (
    <section aria-labelledby={`school-plan-${plan.code}`} className="flex flex-col gap-3 rounded-3xl border bg-card p-4" data-testid="school-plan">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <span aria-hidden className="grid size-11 place-items-center rounded-2xl bg-accent">
            <LayersIcon className="size-6 text-primary" />
          </span>
          <div>
            <h3 id={`school-plan-${plan.code}`} className="text-xl font-extrabold">
              {plan.name}
            </h3>
            <p className="font-mono text-xs text-muted-foreground">{plan.code}</p>
          </div>
        </div>
        <Button className="min-h-11" onClick={() => setAdding(true)}>
          <PlusIcon aria-hidden />
          {t("prices.add")}
        </Button>
      </div>
      {prices.isPending ? <LoadingRows rows={2} /> : null}
      {prices.isError ? <ErrorNotice message={errorMessage(prices.error, t("loadFailed"))} onRetry={() => void prices.refetch()} /> : null}
      {prices.isSuccess && visible.length === 0 ? <p className="text-sm text-muted-foreground">{t("prices.none")}</p> : null}
      <ul className="flex flex-col gap-3">
        {visible.map((price) => (
          <PriceVersion
            key={price.id}
            price={price}
            countryName={countryName(countries, price.countryCode, locale)}
            digits={digitsFor(digits, price.currencyCode)}
            onRetire={() => setRetiring(price)}
          />
        ))}
      </ul>
      {adding ? <AddSchoolPriceDialog plan={plan} countries={countries} onClose={() => setAdding(false)} /> : null}
      {retiring ? <RetireSchoolPriceDialog planCode={plan.code} price={retiring} countryName={countryName(countries, retiring.countryCode, locale)} onClose={() => setRetiring(null)} /> : null}
    </section>
  );
}

function countryName(countries: Country[], code: string, locale: string): string {
  const c = countries.find((x) => x.code === code);
  return c?.nameI18n[locale] ?? c?.nameI18n.en ?? code;
}

function PriceVersion({ price, countryName, digits, onRetire }: { price: PlanPrice; countryName: string; digits: number; onRetire: () => void }) {
  const t = useTranslations("console.schoolBilling");
  const locale = useLocale();
  const formatInstant = useFormatInstant();
  const money = (minor: number) => formatMoney(minor, price.currencyCode, locale, digits);
  const mode = (SCHOOL_PRICING_MODES as readonly string[]).includes(price.pricingMode) ? (price.pricingMode as SchoolPricingMode) : "FLAT";
  return (
    <li className="flex flex-col gap-2 rounded-2xl border p-3" data-testid="school-price">
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-semibold">{countryName}</span>
        <ToneBadge tone={STATE_TONE[price.state] ?? "neutral"}>{t(`state.${price.state}`)}</ToneBadge>
        <ToneBadge tone="neutral">{t(`mode.${mode}`)}</ToneBadge>
        {mode !== "BAND" ? <span className="tabular-nums">{t(mode === "PER_STUDENT" ? "prices.perStudent" : "prices.flat", { amount: money(price.amountMinor ?? 0) })}</span> : null}
        {canRetire(price) ? (
          <Button variant="outline" className="ms-auto min-h-11" onClick={onRetire}>
            {t("prices.retire")}
          </Button>
        ) : null}
      </div>
      {price.state === "SCHEDULED" || price.retiredAt ? (
        <p className="text-sm text-muted-foreground" data-testid="school-price-times">
          {price.state === "SCHEDULED" ? t("prices.startsAt", { when: formatInstant(price.effectiveFrom) }) : ""}
          {price.state === "SCHEDULED" && price.retiredAt ? " · " : ""}
          {price.retiredAt ? t("prices.retiresAt", { when: formatInstant(price.retiredAt) }) : ""}
        </p>
      ) : null}
      {price.tiers.length > 0 ? (
        <table className="w-full text-sm">
          <caption className="sr-only">{t("prices.tiersCaption")}</caption>
          <thead>
            <tr className="text-left text-muted-foreground">
              <th scope="col" className="font-semibold">{t("prices.students")}</th>
              {mode === "BAND" ? <th scope="col" className="text-right font-semibold">{t("prices.bandAmount")}</th> : null}
              <th scope="col" className="text-right font-semibold">{t("prices.discount")}</th>
            </tr>
          </thead>
          <tbody>
            {price.tiers.map((tier) => (
              <tr key={tier.minStudents}>
                <td>{tierRange(tier)}</td>
                {mode === "BAND" ? <td className="text-right tabular-nums">{money(tier.amountMinor ?? 0)}</td> : null}
                <td className="text-right tabular-nums">{tier.discountBasisPoints > 0 ? `${percentText(tier.discountBasisPoints)}%` : "–"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : null}
    </li>
  );
}

const EMPTY_ROW: TierRow = { max: "", amount: "", discount: "" };

/** A new version for one country: the mode, the amount (flat or per student) and the tiers. It starts now; nothing is edited. */
function AddSchoolPriceDialog({ plan, countries, onClose }: { plan: BillingPlan; countries: Country[]; onClose: () => void }) {
  const t = useTranslations("console.schoolBilling");
  const locale = useLocale();
  // the reference list holds the countries the platform serves (the API refuses a currency nobody collects)
  const enabled = countries;
  const [country, setCountry] = useState(enabled[0]?.code ?? "");
  const [mode, setMode] = useState<SchoolPricingMode>("BAND");
  const [amount, setAmount] = useState("");
  const [rows, setRows] = useState<TierRow[]>([{ ...EMPTY_ROW }, { ...EMPTY_ROW }]);
  const [from, setFrom] = useState("");
  const [fromProblem, setFromProblem] = useState<StartProblem | null>(null);
  const zone = useDisplayPlace()?.timeZone ?? FALLBACK_ZONE;
  const [problem, setProblem] = useState<string | null>(null);
  const selected = countries.find((c) => c.code === country);
  const currency = selected?.currency.code ?? "";
  const digits = selected?.currency.minorUnits ?? 2;
  const starts = tierStarts(rows);
  const save = useSubmit({
    mutationFn: (body: Parameters<typeof createPlanPrice>[1], key) => createPlanPrice(plan.code, body, key),
    invalidate: [bk.prices(plan.code)],
    successMessage: t("prices.saved"),
    errorFallback: t("prices.saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: onClose,
  });

  function submit() {
    setProblem(null);
    const start = scheduleStart(from, zone, new Date());
    setFromProblem(start.ok ? null : start.problem);
    if (!start.ok) return;
    const built = buildTiers(mode, rows, currency, digits);
    if ("problem" in built) {
      setProblem(t(`tierProblem.${built.problem}`, { row: built.row + 1 }));
      return;
    }
    let amountMinor: number | undefined;
    if (mode !== "BAND") {
      const parsed = parseMoney(amount, currency, digits);
      if (parsed === null || parsed <= 0) {
        setProblem(t("amountInvalid"));
        return;
      }
      amountMinor = parsed;
    }
    save.mutate({
      countryCode: country,
      currencyCode: currency,
      kind: "STANDARD",
      pricingMode: mode,
      ...(amountMinor !== undefined ? { amountMinor } : {}),
      ...(start.effectiveFrom ? { effectiveFrom: start.effectiveFrom } : {}),
      tiers: built.tiers,
    });
  }

  const error = problem ?? (save.isError ? errorMessage(save.error, t("prices.saveFailed")) : null);
  const preview = mode !== "BAND" && parseMoney(amount, currency, digits) !== null ? formatMoney(parseMoney(amount, currency, digits) ?? 0, currency, locale, digits) : null;

  return (
    <FormDialog title={t("prices.addTitle", { plan: plan.name })} description={t("prices.addBody")} icon={LayersIcon} submitLabel={t("prices.save")} pending={save.isPending} error={error} onSubmit={submit} onClose={onClose}>
      <FormField label={t("prices.country")}>
        {(props) => (
          <Select value={country} onValueChange={setCountry}>
            <SelectTrigger {...props} className="w-full">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {enabled.map((c) => (
                <SelectItem key={c.code} value={c.code}>
                  {countryName(countries, c.code, locale)} ({c.currency.code})
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      <FormField label={t("prices.mode")} hint={t(`modeHint.${mode}`)}>
        {(props) => (
          <Select value={mode} onValueChange={(v) => setMode(v as SchoolPricingMode)}>
            <SelectTrigger {...props} className="w-full">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {SCHOOL_PRICING_MODES.map((m) => (
                <SelectItem key={m} value={m}>
                  {t(`mode.${m}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      <FormField label={t("prices.effectiveFrom")} hint={t("prices.effectiveFromHint", { zone })} error={fromProblem ? t(`prices.startProblem.${fromProblem}`) : null}>
        {(props) => <Input {...props} type="datetime-local" value={from} onChange={(e) => setFrom(e.target.value)} />}
      </FormField>
      {mode !== "BAND" ? (
        <FormField label={mode === "PER_STUDENT" ? t("prices.unitAmount", { currency }) : t("prices.flatAmount", { currency })} hint={preview ? t("prices.savedAs", { amount: preview }) : undefined}>
          {(props) => <Input {...props} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} />}
        </FormField>
      ) : null}
      {mode !== "FLAT" ? (
        <fieldset className="flex flex-col gap-3">
          <legend className="text-sm font-semibold">{mode === "BAND" ? t("prices.bands") : t("prices.tiers")}</legend>
          {rows.map((row, i) => {
            const last = i === rows.length - 1;
            const update = (patch: Partial<TierRow>) => setRows((all) => all.map((r, j) => (j === i ? { ...r, ...patch } : r)));
            return (
              <div key={i} className="grid grid-cols-2 items-end gap-2 sm:grid-cols-[auto_1fr_1fr_1fr_auto]" data-testid="tier-row">
                <span className="col-span-2 text-sm text-muted-foreground sm:col-span-1 sm:pb-3">{t("prices.from", { from: starts[i] ?? "…" })}</span>
                <FormField label={t("prices.to")}>
                  {(props) => <Input {...props} inputMode="numeric" disabled={last} placeholder={last ? t("prices.noEnd") : ""} value={last ? "" : row.max} onChange={(e) => update({ max: e.target.value })} />}
                </FormField>
                {mode === "BAND" ? (
                  <FormField label={t("prices.bandAmountIn", { currency })}>
                    {(props) => <Input {...props} inputMode="decimal" value={row.amount} onChange={(e) => update({ amount: e.target.value })} />}
                  </FormField>
                ) : null}
                <FormField label={t("prices.discountPercent")}>
                  {(props) => <Input {...props} inputMode="decimal" value={row.discount} onChange={(e) => update({ discount: e.target.value })} />}
                </FormField>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon"
                  className="size-11"
                  aria-label={t("prices.removeRow", { row: i + 1 })}
                  disabled={rows.length <= 1}
                  onClick={() => setRows((all) => all.filter((_, j) => j !== i))}
                >
                  <Trash2Icon aria-hidden />
                </Button>
              </div>
            );
          })}
          <Button type="button" variant="outline" className="min-h-11 w-fit" onClick={() => setRows((all) => [...all, { ...EMPTY_ROW }])}>
            <PlusIcon aria-hidden />
            {t("prices.addRow")}
          </Button>
        </fieldset>
      ) : null}
    </FormDialog>
  );
}

/**
 * Stops offering a version of a school plan from a time (blank: now; a version that has not started is withdrawn at its start, the
 * API takes no retirement before it). A school's invoice that was already issued keeps its price; the next one is made from the
 * version in force then, and a country left without a standard price cannot sell the plan.
 */
export function RetireSchoolPriceDialog({ planCode, price, countryName, onClose }: { planCode: string; price: PlanPrice; countryName: string; onClose: () => void }) {
  const t = useTranslations("console.schoolBilling.prices.retireDialog");
  const zone = useDisplayPlace()?.timeZone ?? FALLBACK_ZONE;
  const queryClient = useQueryClient();
  const [at, setAt] = useState("");
  const [problem, setProblem] = useState<StartProblem | null>(null);
  const scheduled = price.state === "SCHEDULED";
  const retire = useMutation({
    gcTime: 0,
    mutationFn: async (effectiveAt: string | undefined) => retirePlanPrice(planCode, price.id, effectiveAt),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: bk.prices(planCode) });
      onClose();
    },
  });
  function submit() {
    const result = retireInstant(at, zone, new Date());
    setProblem(result.ok ? null : result.problem);
    if (result.ok) retire.mutate(result.at ?? (scheduled ? price.effectiveFrom : undefined));
  }
  return (
    <FormDialog
      icon={Trash2Icon}
      title={t("title", { country: countryName })}
      description={t(scheduled ? "descriptionScheduled" : "description")}
      submitLabel={t("submit")}
      pending={retire.isPending}
      error={retire.isError ? errorMessage(retire.error, t("failed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t(scheduled ? "atScheduled" : "at")} hint={t("zoneNote", { zone })} error={problem ? t(`problem.${problem}`) : null}>
        {(props) => <Input {...props} type="datetime-local" value={at} onChange={(e) => setAt(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}
