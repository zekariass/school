"use client";

import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import { invoiceKind, invoiceTone, voidReasonOf, type PlatformInvoice } from "@/lib/tutors/subscription";
import { cn } from "@/lib/utils";

const TONE_CLASS = {
  good: "border-transparent bg-primary/15 text-foreground",
  warn: "border-transparent bg-warning/20 text-foreground",
  neutral: "border-border bg-background text-foreground",
} as const;

/** The invoice's state in words (the colour never carries the meaning alone). A paid invoice is the receipt. */
export function InvoiceStatus({ invoice }: { invoice: Pick<PlatformInvoice, "status" | "voidReasonCode"> }) {
  const t = useTranslations("tutors.subscription.invoice.status");
  const kind = invoiceKind(invoice);
  const reason = kind === "void" ? voidReasonOf(invoice) : null;
  return (
    <Badge variant="outline" className={cn("px-2.5 py-0.5 text-[0.8rem] font-semibold", TONE_CLASS[invoiceTone(kind)])} data-testid="tutor-invoice-status" data-kind={kind}>
      {reason ? t(`voidReason.${reason}`) : t(kind)}
    </Badge>
  );
}
