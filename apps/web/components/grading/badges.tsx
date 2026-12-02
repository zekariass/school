"use client";

import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import type { AssessmentStatus } from "@/lib/grading/types";

/** The status of an assessment, always in words (never colour alone). */
export function StatusBadge({ status, className }: { status: AssessmentStatus; className?: string }) {
  const t = useTranslations("school.grading.status");
  return (
    <Badge
      variant={status === "PUBLISHED" ? "default" : status === "GRADING" ? "secondary" : "outline"}
      className={className}
      data-testid="assessment-status"
      data-status={status}
    >
      {t(status)}
    </Badge>
  );
}
