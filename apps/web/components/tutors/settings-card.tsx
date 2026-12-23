"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useId, useState } from "react";
import { findCountry } from "@school/validation/country";
import { FormField } from "@/components/console/form-field";
import { ChoiceSelect } from "@/components/tutor-directory/choice-select";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { metaQuery } from "@/lib/meta-query";
import { REFERENCE_STALE_MS } from "@/lib/tutor-directory/queries";
import { AGE_GROUPS, RATE_UNITS, type AgeGroup, type RateUnit } from "@/lib/tutor-directory/types";
import { updateDirectorySettings } from "@/lib/tutors/queries";
import { settingsDraft, settingsPatch, settingsProblems } from "@/lib/tutors/teaching";
import type { TutorProfile } from "@/lib/tutors/types";
import { InlineProblem, SavedNote, useApplyProfile, useTutorMutation } from "./shared";
import { Notice } from "@/components/ui/notice";

/** Delivery, learners' ages, the informational rate and whether new learners are accepted. */
export function SettingsCard({ profile, followsServices = false }: { profile: TutorProfile; followsServices?: boolean }) {
  const t = useTranslations("tutors.teaching.settings");
  const td = useTranslations("tutorDirectory");
  const tutors = useTranslations("tutors");
  const apply = useApplyProfile();
  const deliveryError = useId();
  const meta = useQuery({ ...metaQuery, staleTime: REFERENCE_STALE_MS });
  // A saved rate keeps its currency; a new one is in the currency of the tutor's country (from the API, D42).
  const currency = profile.settings?.rate?.currencyCode ?? findCountry(meta.data?.countries ?? [], profile.countryCode)?.currencyCode;
  const saved = settingsDraft(profile.settings);
  const [draft, setDraft] = useState(saved);
  const problems = settingsProblems(draft, currency);
  const patch = settingsPatch(draft, saved, currency);
  const changed = Object.keys(patch).length > 0;
  const valid = followsServices || Object.keys(problems).length === 0;
  const save = useTutorMutation(async () => updateDirectorySettings(patch), async (next) => {
    await apply(next);
    setDraft(settingsDraft(next.settings));
  });
  const toggleAge = (group: AgeGroup, on: boolean) =>
    setDraft({ ...draft, ageGroups: on ? [...draft.ageGroups, group] : draft.ageGroups.filter((g) => g !== group) });

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            if (valid && changed) save.mutate();
          }}
        >
          {followsServices ? (
            <Notice tone="neutral" role="status" data-testid="settings-follow-services">
              {t("followsServices")}
            </Notice>
          ) : (
            <>
              <fieldset className="flex flex-col gap-1" aria-describedby={problems.delivery ? deliveryError : undefined}>
                <legend className="text-sm font-medium">{t("delivery")}</legend>
                <Check label={td("mode.IN_PERSON")} checked={draft.inPerson} onChange={(inPerson) => setDraft({ ...draft, inPerson })} />
                <Check label={td("mode.ONLINE")} checked={draft.online} onChange={(online) => setDraft({ ...draft, online })} />
                {problems.delivery ? (
                  <p id={deliveryError} role="alert" className="text-sm font-medium text-destructive">
                    {t(`problem.${problems.delivery}`)}
                  </p>
                ) : null}
              </fieldset>
              {draft.inPerson ? (
                <FormField label={t("radius")} hint={t("radiusHint")} error={problems.radius ? t(`problem.${problems.radius}`) : null}>
                  {(props) => <Input {...props} inputMode="numeric" className="max-w-40" value={draft.radius} onChange={(e) => setDraft({ ...draft, radius: e.target.value })} />}
                </FormField>
              ) : null}
            </>
          )}
          <fieldset className="flex flex-col gap-1">
            <legend className="text-sm font-medium">{t("ages")}</legend>
            <div className="flex flex-wrap gap-x-6">
              {AGE_GROUPS.map((group) => (
                <Check key={group} label={td(`age.${group}`)} checked={draft.ageGroups.includes(group)} onChange={(on) => toggleAge(group, on)} />
              ))}
            </div>
          </fieldset>
          {followsServices ? null : (
            <>
              {currency ? (
                <div className="grid gap-4 sm:grid-cols-2">
                  <FormField label={t("amount", { currency })} hint={t("amountHint")} error={problems.amount ? t(`problem.${problems.amount}`) : null}>
                    {(props) => <Input {...props} inputMode="decimal" value={draft.amount} onChange={(e) => setDraft({ ...draft, amount: e.target.value })} />}
                  </FormField>
                  <FormField label={t("unit")} error={problems.unit ? t(`problem.${problems.unit}`) : null}>
                    {(props) => (
                      <ChoiceSelect
                        {...props}
                        value={draft.unit}
                        noneLabel={t("unitNone")}
                        options={RATE_UNITS.map((unit) => ({ value: unit, label: td(`rate.unit.${unit}`) }))}
                        onChange={(unit) => setDraft({ ...draft, unit: unit as RateUnit | "" })}
                      />
                    )}
                  </FormField>
                </div>
              ) : meta.isPending ? null : (
                <p className="text-sm text-muted-foreground">{t("noCurrency")}</p>
              )}
            </>
          )}
          <Check label={t("accepting")} checked={draft.accepting} onChange={(accepting) => setDraft({ ...draft, accepting })} />
          {save.isError ? <InlineProblem error={save.error} fallback={tutors("saveFailed")} /> : null}
          <div className="flex flex-wrap items-center gap-3">
            <Button type="submit" disabled={!changed || !valid || save.isPending}>
              {t("save")}
            </Button>
            <SavedNote show={save.isSuccess && !changed} />
          </div>
        </form>
      </CardContent>
    </Card>
  );
}

export function Check({ label, checked, onChange }: { label: string; checked: boolean; onChange: (checked: boolean) => void }) {
  return (
    <label className="flex min-h-11 items-center gap-3 text-sm font-medium">
      <input type="checkbox" className="size-5 accent-primary" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      {label}
    </label>
  );
}
