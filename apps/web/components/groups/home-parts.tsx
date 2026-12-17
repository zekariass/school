"use client";

import { HandCoinsIcon, MapPinIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useAmount } from "@/components/lessons/hooks";
import { ToneBadge } from "@/components/tutors/shared";
import { knownPlaceStatus, placeTone } from "@/lib/groups/places";
import type { GroupArea } from "@/lib/groups/types";
import { localName } from "@/lib/tutor-directory/view";
import { cn } from "@/lib/utils";

/** The chip of a place's state: the colour follows the tone, the meaning is always in the words. */
export function PlaceChip({ status }: { status: string | undefined }) {
  const t = useTranslations("groupClasses.home.status");
  const known = knownPlaceStatus(status);
  return (
    <ToneBadge tone={placeTone(known)} testId="place-status">
      {t(known)}
    </ToneBadge>
  );
}

/** The area a home class is held in (a place, never an address), named in the person's language. */
export function AreaLine({ area, className }: { area: GroupArea | undefined; className?: string }) {
  const t = useTranslations("groupClasses.home");
  const locale = useLocale();
  const name = area ? localName(area.name, locale) : "";
  if (!name) return null;
  return (
    <p className={cn("flex items-center gap-1.5 text-sm text-muted-foreground", className)} data-testid="home-area">
      <MapPinIcon className="size-4 shrink-0 text-primary" aria-hidden />
      <span>{t("heldIn", { area: name })}</span>
    </p>
  );
}

/**
 * The price line of a home class: nothing is paid through the platform, so an amount is only what the tutor told ("about X per class,
 * paid directly to the tutor"), and without one the price is "arranged with the tutor". Never a total, never a payment step.
 */
export function HomePriceLine({ pricePerSessionMinor, currencyCode, className }: { pricePerSessionMinor: number | undefined; currencyCode: string | undefined; className?: string }) {
  const t = useTranslations("groupClasses.home");
  const amount = useAmount();
  return (
    <p className={cn("flex items-start gap-1.5 text-sm", className)} data-testid="home-price">
      <HandCoinsIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
      <span>{pricePerSessionMinor === undefined ? t("priceArranged") : t("priceInformative", { amount: amount(pricePerSessionMinor, currencyCode) })}</span>
    </p>
  );
}

/** The sentence every home screen carries: nothing is paid, held or charged through the platform. */
export function HomeNote({ className }: { className?: string }) {
  const t = useTranslations("groupClasses.home");
  return (
    <p className={cn("flex items-start gap-2 rounded-2xl bg-muted p-3 text-sm", className)} data-testid="home-group-note">
      <HandCoinsIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
      <span>{t("paymentNote")}</span>
    </p>
  );
}
