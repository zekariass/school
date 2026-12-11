"use client";

import { HouseIcon, InfoIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { MessageTutorButton } from "@/components/tutor-inquiries/contact-tutor";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { FAMILY_LIST_HREF } from "@/lib/home/rules";
import { homeServices } from "@/lib/home/services";
import { localName } from "@/lib/tutor-directory/view";
import { unavailableReasonOf } from "@/lib/tutoring/services";
import type { ProfileService } from "@/lib/tutoring/types";
import { PaymentNote } from "./payment-note";
import { RequestDialog } from "./request-form";

/**
 * The panel of a tutor's profile for a **home** service (instead of the online booking panel for that service): "Request a home
 * lesson" opens the request form, and the page says plainly that nothing is paid through the platform. There is no time grid, no
 * price and no Continue: the family sends up to five preferred times and the tutor answers. The button follows the service's own
 * `canBook` (the marketplace is on and the tutor may teach children) and says why it is off in the API's own terms; the API checks
 * everything again at the request. No panel for a tutor without an active HOME service. `now` is the form's clock (tests).
 */
export function HomeRequestPanel({
  tutorId,
  services,
  subjects,
  acceptingLearners,
  viewerZone,
  withMessage,
  now,
}: {
  tutorId: string;
  services: readonly ProfileService[] | undefined;
  subjects: readonly string[];
  acceptingLearners: boolean | undefined;
  /** The person's own zone (their place, D42). */
  viewerZone: string;
  /** Offer "Message tutor" here too: the online panel is not drawn, so this panel carries the contact button. */
  withMessage: boolean;
  now?: number;
}) {
  const t = useTranslations("home.panel");
  const tp = useTranslations("tutoring.panel");
  const locale = useLocale();
  const [open, setOpen] = useState(false);
  const explainId = useId();
  const service = homeServices(services)[0];
  if (!service) return null;

  const places = (service.areas ?? []).map((place) => localName(place.area?.name, locale)).filter(Boolean);
  const canRequest = service.canBook === true;
  const unavailable = unavailableReasonOf(service);
  const reason = canRequest ? null : unavailable ? tp(`unavailable.${unavailable}`) : tp("cannotBook");

  return (
    <section aria-label={t("title")} className="flex flex-col gap-4 rounded-3xl border bg-card p-4 shadow-sm" data-testid="home-request-panel">
      <div className="flex flex-col gap-1">
        <h2 className="flex items-center gap-2 text-xl font-bold">
          <HouseIcon className="size-5 text-primary" aria-hidden />
          {t("title")}
        </h2>
        <p className="text-sm text-muted-foreground">{t("how")}</p>
      </div>
      {places.length > 0 ? (
        <p className="text-sm" data-testid="home-panel-places">
          {t("places", { places: places.join(" · ") })}
        </p>
      ) : null}
      {service.minNoticeHours ? <p className="text-sm text-muted-foreground">{t("notice", { hours: service.minNoticeHours })}</p> : null}
      <PaymentNote />
      <div className="flex flex-col gap-2">
        <Button type="button" className="min-h-12 w-full" disabled={!canRequest} aria-describedby={reason ? explainId : undefined} onClick={() => setOpen(true)} data-testid="home-request-open">
          {t("request")}
        </Button>
        {reason ? (
          <p id={explainId} className="flex items-start gap-1.5 text-sm text-muted-foreground" data-testid="home-request-reason">
            <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {reason}
          </p>
        ) : null}
        {withMessage ? <MessageTutorButton tutorId={tutorId} subjects={subjects} acceptingLearners={acceptingLearners} className="min-h-11 w-full" /> : null}
        <Button asChild variant="ghost" className="min-h-11 w-full">
          <Link href={FAMILY_LIST_HREF}>{t("mine")}</Link>
        </Button>
      </div>
      {open ? <RequestDialog tutorId={tutorId} service={service} zone={viewerZone} {...(now !== undefined ? { now } : {})} onClose={() => setOpen(false)} /> : null}
    </section>
  );
}
