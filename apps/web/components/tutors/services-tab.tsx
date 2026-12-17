"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { PauseIcon, PencilIcon, PlayIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { ServiceKindLabel, useMoneyText } from "@/components/tutoring/service-kind";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Switch } from "@/components/ui/switch";
import { localName } from "@/lib/tutor-directory/view";
import { deleteService, fetchMyServices, pauseService, resumeService, tgk } from "@/lib/tutoring/queries";
import { SERVICE_SWITCHES, homeAvailable, serviceOf } from "@/lib/tutoring/service-form";
import { pricesByLength, serviceKind } from "@/lib/tutoring/services";
import type { DeliveryChoice, ServiceView, ServicesView } from "@/lib/tutoring/types";
import { TUTOR_GC_MS } from "@/lib/tutors/queries";
import type { TutorProfile } from "@/lib/tutors/types";
import { useProblemText, useRefreshProfile } from "./shared";
import { ServiceDialog } from "./service-dialog";

/**
 * The tutor's services: four switches (individual online, individual home, group online, group home), and under each individual
 * one its details with Edit, Pause or Resume, and Delete. The group switches only say they arrive with group classes. Turning a
 * switch on opens the one form that sets the service up; turning it off asks before deleting. Everything the API refuses
 * (the price floor, a closed home switch, a second service of one mode) is shown in its own words. Once a tutor has a service,
 * how they teach and the rate follow the services (the Teaching tab says so).
 */
export function ServicesTab({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutorServices");
  const problemText = useProblemText();
  const services = useQuery({ queryKey: tgk.services, queryFn: fetchMyServices, gcTime: TUTOR_GC_MS, retry: false });
  const [dialog, setDialog] = useState<{ kind: "form"; mode: DeliveryChoice; service?: ServiceView } | { kind: "delete"; service: ServiceView } | null>(null);

  if (services.isError) return <ErrorNotice message={problemText(services.error, t("loadFailed"))} onRetry={() => void services.refetch()} />;
  if (!services.data) return <LoadingRows rows={3} />;
  const view = services.data;

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-services">
      <Card>
        <CardHeader>
          <CardTitle>{t("title")}</CardTitle>
          <CardDescription>{t("hint")}</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-1">
          {view.bookingOpen === false ? (
            <p role="status" className="mb-2 rounded-xl bg-muted p-3 text-sm" data-testid="services-not-open">
              {t("notOpen")}
            </p>
          ) : null}
          <ul className="flex flex-col divide-y">
            {SERVICE_SWITCHES.map((entry) => (
              <li key={entry.key}>
                <SwitchRow
                  entry={entry}
                  view={view}
                  hasPlaces={(profile.locations ?? []).length > 0}
                  onOn={(mode) => setDialog({ kind: "form", mode })}
                  onOff={(service) => setDialog({ kind: "delete", service })}
                />
              </li>
            ))}
          </ul>
        </CardContent>
      </Card>

      {(["ONLINE", "HOME"] as const).map((mode) => {
        const service = serviceOf(view, mode);
        return service ? <ServiceCard key={mode} service={service} view={view} onEdit={() => setDialog({ kind: "form", mode, service })} onDelete={() => setDialog({ kind: "delete", service })} /> : null;
      })}

      {dialog?.kind === "form" ? <ServiceDialog mode={dialog.mode} view={view} profile={profile} {...(dialog.service ? { service: dialog.service } : {})} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "delete" ? <DeleteService service={dialog.service} onClose={() => setDialog(null)} /> : null}
    </div>
  );
}

function SwitchRow({
  entry,
  view,
  hasPlaces,
  onOn,
  onOff,
}: {
  entry: (typeof SERVICE_SWITCHES)[number];
  view: ServicesView;
  hasPlaces: boolean;
  onOn: (mode: DeliveryChoice) => void;
  onOff: (service: ServiceView) => void;
}) {
  const t = useTranslations("tutorServices.switch");
  const labelId = useId();
  const hintId = useId();
  const group = entry.teaching === "GROUP";
  const service = group ? undefined : serviceOf(view, entry.mode);
  const homeClosed = !group && entry.mode === "HOME" && !homeAvailable(view);
  const noPlaces = !group && entry.mode === "HOME" && !homeClosed && !service && !hasPlaces;
  const disabled = group || (!service && (homeClosed || noPlaces));
  const hint = group ? (entry.mode === "ONLINE" ? t("groupOnline") : t("groupHome")) : homeClosed && !service ? t("homeClosed") : noPlaces ? t("noPlaces") : service?.status === "PAUSED" ? t("paused") : null;

  return (
    <div className="flex min-h-14 items-center justify-between gap-4 py-2" data-testid={`switch-${entry.key}`}>
      <div className="min-w-0">
        <p id={labelId} className="font-medium">
          {t(`label.${entry.key}`)}
        </p>
        {hint ? (
          <p id={hintId} className="text-sm text-muted-foreground">
            {hint}
          </p>
        ) : null}
      </div>
      <Switch
        checked={Boolean(service)}
        disabled={disabled}
        aria-labelledby={labelId}
        aria-describedby={hint ? hintId : undefined}
        onCheckedChange={(on) => {
          if (group) return;
          if (on) onOn(entry.mode);
          else if (service) onOff(service);
        }}
      />
    </div>
  );
}

function ServiceCard({ service, view, onEdit, onDelete }: { service: ServiceView; view: ServicesView; onEdit: () => void; onDelete: () => void }) {
  const t = useTranslations("tutorServices.card");
  const td = useTranslations("tutorDirectory");
  const locale = useLocale();
  const money = useMoneyText();
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const refreshProfile = useRefreshProfile();
  const paused = service.status === "PAUSED";
  const toggle = useMutation({
    gcTime: 0,
    mutationFn: () => (paused ? resumeService(service.id ?? "") : pauseService(service.id ?? "")),
    onSuccess: async () => {
      await Promise.all([queryClient.invalidateQueries({ queryKey: tgk.services }), refreshProfile()]);
    },
  });
  const prices = pricesByLength(service.prices);
  const places = (service.locations ?? []).map((place) => [place.neighbourhood, localName(place.area?.name, locale)].filter(Boolean).join(", ")).filter(Boolean);

  return (
    <Card data-testid="service-card" data-kind={serviceKind(service)}>
      <CardHeader>
        <CardTitle className="flex flex-wrap items-center gap-2">
          <ServiceKindLabel kind={serviceKind(service)} className="inline-flex items-center gap-1.5" />
          <Badge variant={paused ? "secondary" : "default"}>{paused ? t("pausedBadge") : t("activeBadge")}</Badge>
        </CardTitle>
        {service.description ? <CardDescription className="break-words whitespace-pre-wrap">{service.description}</CardDescription> : null}
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        <dl className="flex flex-col gap-2 text-sm">
          <Detail label={t("subjects")}>{(service.subjects ?? []).map((s) => s.name).join(" · ")}</Detail>
          {(service.ageGroups ?? []).length > 0 ? <Detail label={t("ages")}>{(service.ageGroups ?? []).map((g) => td(`age.${g}`)).join(", ")}</Detail> : null}
          <Detail label={t("prices")}>
            <ul className="flex flex-wrap gap-2">
              {prices.map((price) => (
                <li key={price.durationMinutes} className="rounded-full border bg-muted/40 px-3 py-1">
                  {t("minutes", { minutes: price.durationMinutes ?? 0 })} · {money(price)}
                </li>
              ))}
            </ul>
          </Detail>
          <Detail label={t("rules")}>{t("rulesValue", { notice: service.minNoticeHours ?? 0, horizon: service.bookingHorizonDays ?? 0, buffer: service.bufferMinutes ?? 0 })}</Detail>
          {places.length > 0 ? <Detail label={t("places")}>{places.join(" · ")}</Detail> : null}
          {service.travelDescription ? <Detail label={t("travel")}>{service.travelDescription}</Detail> : null}
        </dl>
        {view.currencyCode ? null : <p className="text-sm text-muted-foreground">{t("noCurrency")}</p>}
        {toggle.isError ? (
          <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
            {problemText(toggle.error, t("toggleFailed"))}
          </p>
        ) : null}
        <div className="flex flex-wrap gap-2">
          <Button type="button" variant="outline" className="min-h-11" onClick={onEdit}>
            <PencilIcon aria-hidden />
            {t("edit")}
          </Button>
          <Button type="button" variant="outline" className="min-h-11" disabled={toggle.isPending} onClick={() => toggle.mutate()}>
            {paused ? <PlayIcon aria-hidden /> : <PauseIcon aria-hidden />}
            {paused ? t("resume") : t("pause")}
          </Button>
          <Button type="button" variant="ghost" className="min-h-11" onClick={onDelete}>
            <Trash2Icon aria-hidden />
            {t("delete")}
          </Button>
        </div>
        {paused ? <p className="text-sm text-muted-foreground">{t("pausedNote")}</p> : null}
      </CardContent>
    </Card>
  );
}

function Detail({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="grid gap-1 sm:grid-cols-[10rem_1fr]">
      <dt className="font-semibold">{label}</dt>
      <dd className="break-words">{children}</dd>
    </div>
  );
}

function DeleteService({ service, onClose }: { service: ServiceView; onClose: () => void }) {
  const t = useTranslations("tutorServices.delete");
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const refreshProfile = useRefreshProfile();
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deleteService(service.id ?? ""),
    onSuccess: async () => {
      await Promise.all([queryClient.invalidateQueries({ queryKey: tgk.services }), refreshProfile()]);
      onClose();
    },
  });
  return (
    <ConfirmDialog
      title={t("title")}
      description={t("hint")}
      confirmLabel={t("confirm")}
      pending={remove.isPending}
      error={remove.isError ? problemText(remove.error, t("failed")) : null}
      onConfirm={() => remove.mutate()}
      onClose={onClose}
    />
  );
}
