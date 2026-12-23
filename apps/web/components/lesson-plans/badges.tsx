"use client";

import { InfoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import type { Decision, Level, Status } from "@/lib/lesson-plans/types";
import { Notice } from "@/components/ui/notice";

const STATUS_VARIANT = {
  DRAFT: "outline",
  SUBMITTED: "info",
  CHANGES_REQUESTED: "warning",
  APPROVED: "success",
  ARCHIVED: "outline",
} as const satisfies Record<Status, "success" | "info" | "warning" | "destructive" | "outline">;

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
  return <Badge variant={decision === "APPROVED" ? "success" : "destructive"}>{t(decision)}</Badge>;
}

/** A template the API marks as a sample is not an official format, and every screen that shows one says so. */
export function SampleNotice() {
  const t = useTranslations("school.lessonPlans.sample");
  return (
    <Notice tone="neutral" icon={InfoIcon} data-testid="lesson-plan-sample">{t("notice")}
    </Notice>
  );
}
