"use client";

import { useQuery } from "@tanstack/react-query";
import { ChevronRightIcon, GlobeIcon, InfoIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { useCalendarPreference } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice } from "@/components/console/states";
import { MessageTutorButton } from "@/components/tutor-inquiries/contact-tutor";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { SLOTS_STALE_MS, TUTORING_GC_MS, fetchSlots, tgk } from "@/lib/tutoring/queries";
import { lowestPrice, offeredServices, pricesByLength, serviceKind, unavailableReasonOf } from "@/lib/tutoring/services";
import type { BookableSlot, ProfileService } from "@/lib/tutoring/types";
import {
  WEEK_DAYS,
  addDays,
  dayIn,
  firstDayWithSlots,
  formatClock,
  formatDayLong,
  groupByDay,
  previousStart,
  showsTutorZone,
  weekDays,
  weekLimits,
  weekWindow,
  startOfDayIn,
  zoneLabel,
} from "@/lib/tutoring/week";
import { cn } from "@/lib/utils";
import { ServiceKindLabel, useMoneyText } from "./service-kind";
import { WeekStrip } from "./week-strip";
import { ChipCheck } from "@/components/ui/chip";

/** What the family picked: the service, the lesson length and the starting instant (UTC, as the API sent it). */
export interface BookingChoice {
  serviceId: string;
  durationMinutes: number;
  startsAt: string;
  endsAt: string;
}

/** The length chosen by default: an hour when the service offers it, else its shortest. */
export function defaultDuration(service: Pick<ProfileService, "prices"> | undefined): number | undefined {
  const lengths = pricesByLength(service?.prices).map((price) => price.durationMinutes ?? 0);
  return lengths.includes(60) ? 60 : lengths[0];
}

/**
 * The booking panel beside a tutor's profile: a service and a lesson length, a week of days, the time slots the API computes
 * for them (`GET /tutor-directory/tutors/{id}/services/{serviceId}/slots`), shown **in the viewer's zone with the zone
 * named** (the tutor's zone too when it differs), "Continue", "Message tutor" and "From X per lesson".
 *
 * Nothing is booked from here: "Continue" (wired by `LessonBookingPanel` to the confirm page, M46) stays off, with its reason,
 * while the service's `canBook` is false (the marketplace is off or the tutor has not met the requirements to teach children)
 * and until a time is chosen; without an `onContinue` it says booking opens soon. Slots are not even asked for a service that
 * cannot be booked. There is no panel for a tutor without an offered individual service.
 */
export function BookingPanel({
  tutorId,
  services,
  subjects,
  acceptingLearners,
  viewerZone,
  today: todayOverride,
  onContinue,
}: {
  tutorId: string;
  services: readonly ProfileService[] | undefined;
  subjects: readonly string[];
  acceptingLearners: boolean | undefined;
  /** The person's own zone (their place, D42); the panel never reads the browser's. */
  viewerZone: string;
  /** The civil date "today" in `viewerZone`; the panel's clock in tests. */
  today?: string;
  /** Wired by `LessonBookingPanel` (the confirm page); absent, the button stays off. */
  onContinue?: (choice: BookingChoice) => void;
}) {
  const t = useTranslations("tutoring.panel");
  const locale = useLocale();
  const { calendar } = useCalendarPreference();
  const problemText = useProblemText();
  const money = useMoneyText();
  const offered = offeredServices(services);
  const [serviceId, setServiceId] = useState(offered[0]?.id ?? "");
  const service = offered.find((s) => s.id === serviceId) ?? offered[0];
  const [chosenLength, setChosenLength] = useState<number | undefined>(undefined);
  const lengths = pricesByLength(service?.prices);
  const duration = chosenLength !== undefined && lengths.some((p) => p.durationMinutes === chosenLength) ? chosenLength : defaultDuration(service);
  // The panel's clock is read once, when it opens: a week strip that moved at midnight under the person's finger would be worse.
  const [openedAt] = useState(() => Date.now());
  const today = todayOverride ?? dayIn(openedAt, viewerZone);
  const [weekStart, setWeekStart] = useState(today);
  const [pickedDay, setPickedDay] = useState<string | null>(null);
  const [pickedSlot, setPickedSlot] = useState<string | null>(null);
  const explainId = useId();

  const canBook = service?.canBook === true;
  const strip = weekDays(weekStart, WEEK_DAYS);
  const limits = weekLimits(weekStart, today, service?.bookingHorizonDays);
  const window = weekWindow(weekStart, viewerZone);
  const slotsQuery = useQuery({
    queryKey: tgk.slots(tutorId, service?.id ?? "", duration ?? 0, window.from),
    queryFn: () => fetchSlots(tutorId, service?.id ?? "", { duration: duration ?? 0, from: window.from, to: window.to }),
    enabled: canBook && Boolean(service?.id) && duration !== undefined,
    gcTime: TUTORING_GC_MS,
    staleTime: SLOTS_STALE_MS,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
  });

  if (!service || offered.length === 0) return null;

  const days = groupByDay(slotsQuery.data?.slots, viewerZone);
  const available = new Set(strip.filter((day) => (days.get(day)?.length ?? 0) > 0));
  const chosenDay = pickedDay && available.has(pickedDay) ? pickedDay : firstDayWithSlots(days, strip);
  const slots: BookableSlot[] = chosenDay ? (days.get(chosenDay) ?? []) : [];
  const chosenSlot = slots.find((slot) => slot.startsAt === pickedSlot);
  const tutorZone = slotsQuery.data?.timeZone;
  // The offset is the one of the day shown (the week's first day before there is one): a week that crosses a clock change names the right one.
  const zoneAt = startOfDayIn(chosenDay ?? strip[0] ?? today, viewerZone);
  const lowest = lowestPrice(offered);

  const unavailable = unavailableReasonOf(service);
  // The API's reason is named, and nothing more; without a reason it is the one general sentence.
  const reason = !canBook ? (unavailable ? t(`unavailable.${unavailable}`) : t("cannotBook")) : !onContinue ? t("bookingSoon") : !chosenSlot ? t("pickATime") : null;
  const selection: BookingChoice | null = chosenSlot && service.id && duration !== undefined && chosenSlot.startsAt && chosenSlot.endsAt ? { serviceId: service.id, durationMinutes: duration, startsAt: chosenSlot.startsAt, endsAt: chosenSlot.endsAt } : null;

  return (
    <section aria-label={t("title")} className="flex flex-col gap-4 rounded-lg border bg-card p-4" data-testid="booking-panel">
      <div className="flex flex-col gap-1">
        <h2 className="text-title2">{t("title")}</h2>
        <p className="flex flex-wrap items-center gap-x-2 text-sm text-muted-foreground">
          {duration !== undefined ? <span>{t("minutes", { minutes: duration })}</span> : null}
          <ServiceKindLabel kind={serviceKind(service)} className="inline-flex items-center gap-1.5" />
        </p>
      </div>

      {offered.length > 1 || lengths.length > 1 ? (
        <div className="grid gap-3">
          {offered.length > 1 ? (
            <ServiceSelect
              label={t("service")}
              value={service.id ?? ""}
              options={offered.map((s) => ({ value: s.id ?? "", kind: serviceKind(s) }))}
              onChange={(id) => {
                setServiceId(id);
                setChosenLength(undefined);
                setPickedDay(null);
                setPickedSlot(null);
              }}
            />
          ) : null}
          {lengths.length > 1 ? (
            <FormField label={t("length")}>
              {(props) => (
                <Select
                  value={String(duration ?? "")}
                  onValueChange={(value) => {
                    setChosenLength(Number(value));
                    setPickedSlot(null);
                  }}
                >
                  <SelectTrigger {...props} className="w-full">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    {lengths.map((price) => (
                      <SelectItem key={price.durationMinutes} value={String(price.durationMinutes)}>
                        {t("lengthOption", { minutes: price.durationMinutes ?? 0, amount: money(price) })}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              )}
            </FormField>
          ) : null}
        </div>
      ) : null}

      {canBook ? (
        <div className="flex flex-col gap-3 rounded-lg bg-muted/50 p-3">
          <WeekStrip
            days={strip}
            chosen={chosenDay}
            available={available}
            canGoBack={limits.canGoBack}
            canGoForward={limits.canGoForward}
            loading={slotsQuery.isFetching}
            onChoose={(day) => {
              setPickedDay(day);
              setPickedSlot(null);
            }}
            onBack={() => {
              setWeekStart(previousStart(weekStart, today));
              setPickedDay(null);
              setPickedSlot(null);
            }}
            onForward={() => {
              setWeekStart(addDays(weekStart, WEEK_DAYS));
              setPickedDay(null);
              setPickedSlot(null);
            }}
          />
          {slotsQuery.isError ? <ErrorNotice message={problemText(slotsQuery.error, t("loadFailed"))} onRetry={() => void slotsQuery.refetch()} /> : null}
          {slotsQuery.isPending && !slotsQuery.isError ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("loading")}
            </p>
          ) : null}
          {slotsQuery.data && chosenDay ? (
            <div className="flex flex-col gap-2">
              <h3 className="text-sm font-semibold">{formatDayLong(chosenDay, locale, calendar)}</h3>
              <ul className="grid grid-cols-3 gap-2" aria-label={t("times")} data-testid="booking-slots">
                {slots.map((slot) => (
                  <li key={slot.startsAt}>
                    <button
                      type="button"
                      aria-pressed={slot.startsAt === pickedSlot}
                      onClick={() => setPickedSlot(slot.startsAt ?? null)}
                      className={cn(
                        "inline-flex min-h-11 w-full items-center justify-center gap-1.5 rounded-md border-[1.5px] px-2 text-sm font-semibold transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none",
                        slot.startsAt === pickedSlot ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed",
                      )}
                    >
                      <ChipCheck selected={slot.startsAt === pickedSlot} />
                      {formatClock(slot.startsAt ?? "", viewerZone, locale)}
                    </button>
                  </li>
                ))}
              </ul>
            </div>
          ) : null}
          {slotsQuery.data && !chosenDay ? (
            <p role="status" className="text-sm text-muted-foreground" data-testid="booking-no-slots">
              {t("noSlots")}
            </p>
          ) : null}
          <p className="flex items-start gap-1.5 text-xs text-muted-foreground" data-testid="booking-zone">
            <GlobeIcon className="mt-0.5 size-3.5 shrink-0" aria-hidden />
            <span>
              {t("yourZone", { zone: zoneLabel(viewerZone, zoneAt, locale) })}
              {showsTutorZone(viewerZone, tutorZone, zoneAt) && tutorZone ? ` ${t("tutorZone", { zone: zoneLabel(tutorZone, zoneAt, locale) })}` : ""}
            </span>
          </p>
        </div>
      ) : null}

      <div className="flex flex-col gap-2">
        <Button type="button" className="min-h-12 w-full" disabled={reason !== null} aria-describedby={reason ? explainId : undefined} onClick={() => selection && onContinue?.(selection)} data-testid="booking-continue">
          {t("continue")}
          <ChevronRightIcon className="size-4 rtl:rotate-180" aria-hidden />
        </Button>
        {reason ? (
          <p id={explainId} className="flex items-start gap-1.5 text-sm text-muted-foreground" data-testid="booking-reason">
            <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {reason}
          </p>
        ) : null}
        <MessageTutorButton tutorId={tutorId} subjects={subjects} acceptingLearners={acceptingLearners} className="min-h-11 w-full" />
      </div>

      {lowest ? (
        <p className="border-t pt-3 text-sm" data-testid="booking-from">
          {t("from", { amount: money(lowest), minutes: lowest.durationMinutes ?? 0 })}
        </p>
      ) : null}
    </section>
  );
}

function ServiceSelect({ label, value, options, onChange }: { label: string; value: string; options: readonly { value: string; kind: ReturnType<typeof serviceKind> }[]; onChange: (id: string) => void }) {
  const t = useTranslations("tutoring.service.kind");
  return (
    <FormField label={label}>
      {(props) => (
        <Select value={value} onValueChange={onChange}>
          <SelectTrigger {...props} className="w-full">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {options.map((option) => (
              <SelectItem key={option.value} value={option.value}>
                {t(option.kind)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      )}
    </FormField>
  );
}
