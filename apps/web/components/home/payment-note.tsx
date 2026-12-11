"use client";

import { HandCoinsIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { cn } from "@/lib/utils";

/** The line every home screen carries: nothing is paid or charged through the platform; the family and the tutor arrange it directly. */
export function PaymentNote({ className }: { className?: string }) {
  const t = useTranslations("home.payment");
  return (
    <p className={cn("flex items-start gap-2 rounded-2xl bg-muted p-3 text-sm", className)} data-testid="home-payment-note">
      <HandCoinsIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
      <span>{t("note")}</span>
    </p>
  );
}
