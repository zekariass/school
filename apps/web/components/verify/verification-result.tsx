"use client";

import {
  BadgeCheckIcon,
  CircleHelpIcon,
  CircleXIcon,
  ClockIcon,
  FileCheckIcon,
  ReplaceIcon,
  TriangleAlertIcon,
  type LucideIcon,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { AuthCardTitle } from "@/components/auth/auth-card-title";
import { useFormatDate } from "@/components/calendar-preference";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { useRouter } from "@/i18n/navigation";
import { formatMoney } from "@/lib/fees/money";
import type { VerificationOutcome, VerificationStatus } from "@/lib/server/verify-document";
import { cn } from "@/lib/utils";

const LOOK: Record<VerificationStatus, { icon: LucideIcon; tone: string }> = {
  VALID: { icon: BadgeCheckIcon, tone: "border-primary bg-accent" },
  SUPERSEDED: { icon: ReplaceIcon, tone: "border-border bg-muted" },
  REVOKED: { icon: CircleXIcon, tone: "border-destructive bg-destructive/10" },
  VOIDED: { icon: CircleXIcon, tone: "border-destructive bg-destructive/10" },
  UNKNOWN: { icon: CircleHelpIcon, tone: "border-border bg-muted" },
};

/** What the school's records say about a printed document or receipt: exactly the fields of the public answer. */
export function VerificationResult({ outcome }: { outcome: VerificationOutcome }) {
  const t = useTranslations("verifyDocument");
  const formatDate = useFormatDate();
  const router = useRouter();
  const locale = useLocale();

  let body: React.ReactNode;
  if (outcome.kind === "answer") {
    const { icon: Icon, tone } = LOOK[outcome.status];
    const rows = [
      [t("documentType"), outcome.documentType ? t(`types.${outcome.documentType}`) : null],
      [t("school"), outcome.schoolName ?? null],
      [t("receiptNumber"), outcome.receiptNumber ?? null],
      [
        t("amount"),
        outcome.amountMinor !== undefined && outcome.currencyCode ? formatMoney(outcome.amountMinor, outcome.currencyCode, locale) : null,
      ],
      [t("issuedOn"), outcome.issuedOn ? formatDate(outcome.issuedOn) : null],
    ].filter((row): row is [string, string] => row[1] !== null);
    body = (
      <>
        <div className={cn("flex items-start gap-3 rounded-2xl border-2 p-4", tone)} data-testid={`verification-${outcome.status}`}>
          <Icon aria-hidden className="size-7 shrink-0" />
          <div className="min-w-0">
            <h2 className="font-heading text-title2">{t(`status.${outcome.status}.title`)}</h2>
            <p className="text-sm">{t(`status.${outcome.status}.detail`)}</p>
          </div>
        </div>
        {rows.length > 0 ? (
          <>
            <dl className="flex flex-col divide-y">
              {rows.map(([term, value]) => (
                <div key={term} className="flex flex-wrap justify-between gap-x-4 gap-y-1 py-3">
                  <dt className="text-sm text-muted-foreground">{term}</dt>
                  <dd className="font-semibold break-words">{value}</dd>
                </div>
              ))}
            </dl>
            <p className="text-sm text-muted-foreground">{t("compare")}</p>
          </>
        ) : null}
      </>
    );
  } else {
    const limited = outcome.kind === "limited";
    const Icon = limited ? ClockIcon : TriangleAlertIcon;
    body = (
      <>
        <div role="alert" className="flex items-start gap-3 rounded-2xl bg-destructive/10 p-4" data-testid={`verification-${outcome.kind}`}>
          <Icon aria-hidden className="size-6 shrink-0 text-destructive" />
          <div className="min-w-0 text-sm">
            <h2 className="font-heading text-heading">{t(limited ? "limitedTitle" : "unavailableTitle")}</h2>
            <p>{outcome.kind === "limited" ? (outcome.message ?? t("limited")) : t("unavailable")}</p>
            {outcome.kind === "limited" && outcome.retryAfter ? <p>{t("retryIn", { seconds: outcome.retryAfter })}</p> : null}
          </div>
        </div>
        <Button onClick={() => router.refresh()}>{t("again")}</Button>
      </>
    );
  }

  return (
    <Card className="w-full max-w-md">
      <AuthCardTitle icon={FileCheckIcon} title={t("title")} description={t("intro")} />
      <CardContent className="flex flex-col gap-4">{body}</CardContent>
    </Card>
  );
}
