"use client";

import { AlarmClockIcon, CheckCircle2Icon, ClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Badge } from "@/components/ui/badge";
import { dueState, statusTone, attemptStateKey } from "@/lib/assignments/view";
import type { AssignmentStatus, Submission } from "@/lib/assignments/types";
import { cn } from "@/lib/utils";

const TONE: Record<ReturnType<typeof statusTone>, { variant: "outline" | "secondary" | "default"; className?: string }> = {
  neutral: { variant: "outline" },
  info: { variant: "secondary" },
  success: { variant: "default" },
  warning: { variant: "outline", className: "border-warning/60 bg-warning/15 text-foreground" },
};

/** The status of an assignment, always in words (never colour alone). */
export function StatusBadge({ status, className }: { status: AssignmentStatus; className?: string }) {
  const t = useTranslations("school.assignments.status");
  const tone = TONE[statusTone(status)];
  return (
    <Badge variant={tone.variant} className={cn(tone.className, className)} data-testid="assignment-status" data-status={status}>
      {t(status)}
    </Badge>
  );
}

/** The state of the student's latest attempt (words, plus a "late" mark when it was handed in late). */
export function AttemptBadge({ latest, className }: { latest: Pick<Submission, "status" | "late"> | undefined; className?: string }) {
  const t = useTranslations("school.assignments.state");
  const key = attemptStateKey(latest);
  const done = key === "RETURNED";
  return (
    <span className={cn("inline-flex flex-wrap items-center gap-1", className)}>
      <Badge variant={done ? "default" : key === "RESUBMIT_REQUESTED" ? "outline" : "secondary"} className={key === "RESUBMIT_REQUESTED" ? "border-warning/60 bg-warning/15 text-foreground" : undefined} data-testid="assignment-state" data-state={key}>
        {done ? <CheckCircle2Icon aria-hidden /> : null}
        {t(key)}
      </Badge>
      {latest?.late ? (
        <Badge variant="outline" data-testid="assignment-late">
          {t("late")}
        </Badge>
      ) : null}
    </span>
  );
}

/** "Due today", "Past due": how near the deadline is (the clock is read once, when the badge first shows). */
export function DueBadge({ dueAt, className }: { dueAt: string | undefined; className?: string }) {
  const t = useTranslations("school.assignments.due");
  const [now] = useState(() => new Date());
  const state = dueState(dueAt, now);
  if (state === "none" || state === "later") return null;
  return (
    <Badge variant="outline" className={cn(state === "overdue" ? "border-destructive/60 text-destructive" : "border-warning/60 bg-warning/15 text-foreground", className)} data-testid="assignment-due-badge" data-due={state}>
      {state === "overdue" ? <AlarmClockIcon aria-hidden /> : <ClockIcon aria-hidden />}
      {t(state)}
    </Badge>
  );
}
