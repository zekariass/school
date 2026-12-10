"use client";

import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import type { InquirySummary } from "@/lib/tutor-inquiries/types";
import type { CounterpartLabel, InquiryState } from "@/lib/tutor-inquiries/view";

/** The other side as words: the tutor's public name (or a neutral label when there is none), or "Parent" / "Learner". */
export function useCounterpartText(label: CounterpartLabel): string {
  const t = useTranslations("tutorInquiries");
  if (label.kind === "role") return t(`role.${label.role}`);
  return label.name || t("role.TUTOR");
}

/**
 * One word for where the conversation stands, from the API's `status` and (in a conversation) `canPost`. A tutor sees "waiting
 * for your reply" for an inquiry they have not answered; the person who was blocked sees only "closed" (the API sends nothing
 * more).
 */
export function StatusPill({ summary, state }: { summary: Pick<InquirySummary, "status" | "myRole">; state?: InquiryState }) {
  const t = useTranslations("tutorInquiries.status");
  const closed = summary.status === "CLOSED" || summary.status === "BLOCKED";
  const key = closed ? "closed" : state === "readOnly" ? "readOnly" : summary.status === "OPEN" ? (summary.myRole === "TUTOR" ? "waitingForYou" : "waitingForReply") : "open";
  return (
    <Badge variant={key === "waitingForYou" ? "default" : "secondary"} data-testid="inquiry-status" data-status={key}>
      {t(key)}
    </Badge>
  );
}
