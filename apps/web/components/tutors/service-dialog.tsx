"use client";

import { useQueryClient } from "@tanstack/react-query";
import { BriefcaseIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { formatMoney } from "@/lib/fees/money";
import { AGE_GROUPS, type AgeGroup } from "@/lib/tutor-directory/types";
import { localName } from "@/lib/tutor-directory/view";
import { createService, tgk, updateService } from "@/lib/tutoring/queries";
import {
  SERVICE_LIMITS,
  createBody,
  draftOf,
  floorFor,
  isValid,
  newDraft,
  priceProblemOf,
  serviceProblems,
  updateBody,
  type ServiceDraft,
} from "@/lib/tutoring/service-form";
import type { DeliveryChoice, MediaFormat, ServiceCreate, ServiceUpdate, ServiceView, ServicesView } from "@/lib/tutoring/types";
import type { TutorProfile } from "@/lib/tutors/types";
import { useProblemText, useRefreshProfile, useTutorMutation } from "./shared";

/**
 * Sets up or changes one individual service (online with a media format, or at home with the tutor's own places). The lengths
 * and the currency come from the API (`GET /tutors/me/services`); an online price below the floor it announces is marked
 * before saving and refused by the API in its own words, with the floor, so a tutor is never surprised. The description and the
 * travel note are read by families and reviewed with the listing. What is typed lives in this dialog's state only.
 */
export function ServiceDialog({ mode, service, view, profile, onClose }: { mode: DeliveryChoice; service?: ServiceView; view: ServicesView; profile: TutorProfile; onClose: () => void }) {
  const t = useTranslations("tutorServices.form");
  const td = useTranslations("tutorDirectory");
  const locale = useLocale();
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const refreshProfile = useRefreshProfile();
  const currency = view.currencyCode;
  const [draft, setDraft] = useState<ServiceDraft>(() => (service ? draftOf(service, view.durations, currency) : newDraft(mode, view.durations)));
  const [submitted, setSubmitted] = useState(false);
  const problems = serviceProblems(draft, currency, view.floors);
  const set = (patch: Partial<ServiceDraft>) => setDraft((current) => ({ ...current, ...patch }));
  const home = draft.deliveryMode === "HOME";

  // The request is the mutation's variable: a create keeps its `Idempotency-Key` only while the same request is retried.
  const save = useTutorMutation(
    async (vars: { create: ServiceCreate } | { update: ServiceUpdate | null }, key) => {
      if ("create" in vars) return createService(vars.create, key);
      return vars.update && service?.id ? updateService(service.id, vars.update) : (service as ServiceView);
    },
    async () => {
      await Promise.all([queryClient.invalidateQueries({ queryKey: tgk.services }), refreshProfile()]);
      onClose();
    },
  );
  const refusal = priceProblemOf(save.error);
  const refusedFloorMinor = refusal?.code === "tutoring.price_below_floor" ? refusal.floorMinor : undefined;
  const refusedLength = refusal?.durationMinutes;

  const toggle = <T extends string>(list: readonly T[], item: T, on: boolean): T[] => (on ? [...list, item] : list.filter((x) => x !== item));
  const subjectsError = submitted && problems.form.includes("subjectsRequired") ? t("problem.subjectsRequired") : null;
  const placesError = submitted && problems.form.includes("placesRequired") ? t("problem.placesRequired") : null;
  const pricesError = submitted && problems.form.includes("pricesRequired") ? t("problem.pricesRequired") : null;

  return (
    <FormDialog
      title={service ? t(`editTitle.${draft.deliveryMode}`) : t(`addTitle.${draft.deliveryMode}`)}
      description={t("hint")}
      icon={BriefcaseIcon}
      submitLabel={service ? t("saveChanges") : t("add")}
      pending={save.isPending}
      error={save.isError ? problemText(save.error, t("saveFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setSubmitted(true);
        if (!isValid(problems) || !currency) return;
        save.mutate(service?.id ? { update: updateBody(draft, service, currency) } : { create: createBody(draft, currency) });
      }}
      className="sm:max-w-2xl"
    >
      {!home ? (
        <FormField label={t("media")} hint={service ? t("mediaFixed") : t("mediaHint")}>
          {(props) => (
            <Select value={draft.mediaFormat} disabled={Boolean(service)} onValueChange={(value) => set({ mediaFormat: value as MediaFormat })}>
              <SelectTrigger {...props} className="w-full">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="VIDEO">{t("mediaOption.VIDEO")}</SelectItem>
                <SelectItem value="AUDIO">{t("mediaOption.AUDIO")}</SelectItem>
              </SelectContent>
            </Select>
          )}
        </FormField>
      ) : null}

      <FormField label={t("description")} hint={t("descriptionHint", { max: SERVICE_LIMITS.description })} error={problems.form.includes("descriptionLong") ? t("problem.descriptionLong", { max: SERVICE_LIMITS.description }) : null}>
        {(props) => <Textarea {...props} value={draft.description} onChange={(e) => set({ description: e.target.value })} />}
      </FormField>

      <fieldset className="flex flex-col gap-1" aria-describedby={subjectsError ? "service-subjects-error" : undefined}>
        <legend className="text-sm font-medium">{t("subjects")}</legend>
        {(profile.subjects ?? []).length === 0 ? <p className="text-sm text-muted-foreground">{t("noSubjects")}</p> : null}
        {(profile.subjects ?? []).map((subject) =>
          subject.id ? (
            <label key={subject.id} className="flex min-h-11 items-center gap-3 text-sm">
              <input type="checkbox" className="size-5 accent-primary" checked={draft.subjectIds.includes(subject.id)} onChange={(e) => set({ subjectIds: toggle(draft.subjectIds, subject.id!, e.target.checked) })} />
              {subject.subjectName}
            </label>
          ) : null,
        )}
        {subjectsError ? (
          <p id="service-subjects-error" role="alert" className="text-sm font-medium text-destructive">
            {subjectsError}
          </p>
        ) : null}
      </fieldset>

      <fieldset className="flex flex-col gap-1">
        <legend className="text-sm font-medium">{t("ages")}</legend>
        <div className="flex flex-wrap gap-x-6">
          {AGE_GROUPS.map((group) => (
            <label key={group} className="flex min-h-11 items-center gap-3 text-sm">
              <input type="checkbox" className="size-5 accent-primary" checked={draft.ageGroups.includes(group)} onChange={(e) => set({ ageGroups: toggle<AgeGroup>(draft.ageGroups, group, e.target.checked) })} />
              {td(`age.${group}`)}
            </label>
          ))}
        </div>
        <p className="text-sm text-muted-foreground">{t("agesHint")}</p>
      </fieldset>

      <fieldset className="flex flex-col gap-3" aria-describedby={pricesError ? "service-prices-error" : undefined}>
        <legend className="text-sm font-medium">{currency ? t("prices", { currency }) : t("pricesNoCurrency")}</legend>
        {draft.prices.length === 0 ? <p className="text-sm text-muted-foreground">{t("noLengths")}</p> : null}
        <div className="grid gap-3 sm:grid-cols-2">
          {draft.prices.map((row) => {
            const floor = !home ? floorFor(view.floors, draft.mediaFormat, row.duration) : undefined;
            const invalid = problems.priceInvalid.includes(row.duration);
            const below = problems.belowFloor.includes(row.duration) || (refusedFloorMinor !== undefined && refusedLength === row.duration);
            const shownFloor = floor ?? (refusedLength === row.duration ? refusedFloorMinor : undefined);
            return (
              <FormField
                key={row.duration}
                label={t("priceFor", { minutes: row.duration })}
                hint={shownFloor !== undefined && currency ? t("floor", { amount: formatMoney(shownFloor, currency, locale) }) : undefined}
                error={invalid ? t("problem.priceInvalid") : below && shownFloor !== undefined && currency ? t("problem.belowFloor", { amount: formatMoney(shownFloor, currency, locale) }) : null}
              >
                {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={row.amount} onChange={(e) => set({ prices: draft.prices.map((p) => (p.duration === row.duration ? { ...p, amount: e.target.value } : p)) })} />}
              </FormField>
            );
          })}
        </div>
        {view.floorsUnavailable ? <p className="text-sm text-muted-foreground">{t("floorsUnavailable")}</p> : null}
        {pricesError ? (
          <p id="service-prices-error" role="alert" className="text-sm font-medium text-destructive">
            {pricesError}
          </p>
        ) : null}
      </fieldset>

      <div className="grid gap-3 sm:grid-cols-3">
        <FormField label={t("notice")} hint={t("noticeHint")} error={problems.form.includes("noticeInvalid") ? t("problem.noticeInvalid", { max: SERVICE_LIMITS.notice.max }) : null}>
          {(props) => <Input {...props} inputMode="numeric" value={draft.minNoticeHours} onChange={(e) => set({ minNoticeHours: e.target.value })} />}
        </FormField>
        <FormField label={t("horizon")} hint={t("horizonHint")} error={problems.form.includes("horizonInvalid") ? t("problem.horizonInvalid", { max: SERVICE_LIMITS.horizon.max }) : null}>
          {(props) => <Input {...props} inputMode="numeric" value={draft.bookingHorizonDays} onChange={(e) => set({ bookingHorizonDays: e.target.value })} />}
        </FormField>
        <FormField label={t("buffer")} hint={t("bufferHint")} error={problems.form.includes("bufferInvalid") ? t("problem.bufferInvalid", { max: SERVICE_LIMITS.buffer.max }) : null}>
          {(props) => <Input {...props} inputMode="numeric" value={draft.bufferMinutes} onChange={(e) => set({ bufferMinutes: e.target.value })} />}
        </FormField>
      </div>

      {home ? (
        <>
          <fieldset className="flex flex-col gap-1" aria-describedby={placesError ? "service-places-error" : undefined}>
            <legend className="text-sm font-medium">{t("places")}</legend>
            {(profile.locations ?? []).length === 0 ? <p className="text-sm text-muted-foreground">{t("noPlaces")}</p> : null}
            {(profile.locations ?? []).map((location) =>
              location.id ? (
                <label key={location.id} className="flex min-h-11 items-center gap-3 text-sm">
                  <input type="checkbox" className="size-5 accent-primary" checked={draft.locationIds.includes(location.id)} onChange={(e) => set({ locationIds: toggle(draft.locationIds, location.id!, e.target.checked) })} />
                  {[location.neighbourhood, localName(location.area?.name, locale)].filter(Boolean).join(", ")}
                </label>
              ) : null,
            )}
            {draft.locationIds.length > SERVICE_LIMITS.places ? <p role="alert" className="text-sm font-medium text-destructive">{t("problem.placesMany", { max: SERVICE_LIMITS.places })}</p> : null}
            {placesError ? (
              <p id="service-places-error" role="alert" className="text-sm font-medium text-destructive">
                {placesError}
              </p>
            ) : null}
          </fieldset>
          <FormField label={t("travel")} hint={t("travelHint", { max: SERVICE_LIMITS.travel })} error={problems.form.includes("travelLong") ? t("problem.travelLong", { max: SERVICE_LIMITS.travel }) : null}>
            {(props) => <Textarea {...props} value={draft.travelDescription} onChange={(e) => set({ travelDescription: e.target.value })} />}
          </FormField>
        </>
      ) : null}
      <p className="text-sm text-muted-foreground">{t("reviewNote")}</p>
    </FormDialog>
  );
}
