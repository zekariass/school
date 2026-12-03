"use client";

import { InfoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import type { Decision, Level, Status } from "@/lib/lesson-plans/types";

const STATUS_VARIANT = {
  DRAFT: "outline",
  SUBMITTED: "secondary",
  CHANGES_REQUESTED: "destructive",
  APPROVED: "default",
  ARCHIVED: "outline",
} as const satisfies Record<Status, "default" | "secondary" | "destructive" | "outline">;

export function StatusBadge({ status }: { status: Status }) {
  const t = useTranslations("school.lessonPlans.statuses");
  return (
    <Badge variant={STATUS_VARIANT[status]} data-testid={`lesson-plan-status-${status}`}>
      {t(status)}
    </Badge>
  );
}

export function LevelBadge({ level }: { level: Level }) {
  const t = useTranslations("school.lessonPlans.levels");
  return <Badge variant="secondary">{t(level)}</Badge>;
}

export function DecisionBadge({ decision }: { decision: Decision }) {
  const t = useTranslations("school.lessonPlans.statuses");
  return <Badge variant={decision === "APPROVED" ? "default" : "destructive"}>{t(decision)}</Badge>;
}

/** A template the API marks as a sample is not an official format, and every screen that shows one says so. */
export function SampleNotice() {
  const t = useTranslations("school.lessonPlans.sample");
  return (
    <p className="flex items-start gap-2 rounded-2xl border bg-muted p-3 text-sm" data-testid="lesson-plan-sample">
      <InfoIcon aria-hidden className="mt-0.5 size-4 shrink-0 text-primary" />
      {t("notice")}
    </p>
  );
}
