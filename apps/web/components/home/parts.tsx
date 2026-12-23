"use client";

import { useMutation } from "@tanstack/react-query";
import type { LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { useWhen } from "@/components/lessons/hooks";
import { Button } from "@/components/ui/button";
import { timeKey } from "@/lib/home/rules";
import type { HomeReason, HomeTime } from "@/lib/home/types";
import { cn } from "@/lib/utils";
import { useHomeProblemText, useReasonText } from "./hooks";

/**
 * Tick the times that are agreed (every one is ticked at first, so "Accept" with no change agrees to all of them). Nothing ticked
 * is not an answer: the caller keeps the button off. Times are shown in the person's own zone with the zone named.
 */
export function TimeChoice({
  legend,
  times,
  selected,
  onToggle,
  testId,
}: {
  legend: string;
  times: readonly HomeTime[];
  selected: ReadonlySet<string>;
  onToggle: (key: string) => void;
  testId: string;
}) {
  const t = useTranslations("home.times");
  const when = useWhen();
  return (
    <fieldset className="flex flex-col gap-2" data-testid={testId}>
      <legend className="mb-1 text-sm font-semibold">{legend}</legend>
      {times.map((time) => {
        const key = timeKey(time);
        const checked = selected.has(key);
        return (
          <label
            key={key}
            className={cn(
              "flex min-h-11 cursor-pointer items-center gap-3 rounded-md border px-3 py-2 text-sm has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-ring has-[:focus-visible]:ring-offset-2 has-[:focus-visible]:ring-offset-background",
              checked ? "border-primary bg-accent" : "hover:bg-muted/60",
            )}
          >
            <input type="checkbox" className="size-5 accent-primary" checked={checked} onChange={() => onToggle(key)} />
            <span>
              {when.range(time.startsAt, time.endsAt)} <span className="text-muted-foreground">· {t("minutes", { minutes: time.durationMinutes ?? 0 })}</span>
            </span>
          </label>
        );
      })}
      <p className="text-xs text-muted-foreground">{t("yourZone", { zone: when.zoneName(times[0]?.startsAt) })}</p>
    </fieldset>
  );
}

/**
 * One answer with a reason from a closed list (decline, cancel): a button, then the one reason dialog. Nothing is typed; the
 * mutation is dropped at once (`gcTime: 0`), the API's refusal is shown inline in its own words and the request on the page is
 * replaced by the answer.
 */
export function ReasonAction({
  label,
  title,
  description,
  confirmLabel,
  codes,
  icon,
  run,
  onDone,
  testId,
  variant = "outline",
}: {
  label: string;
  title: string;
  description?: string;
  confirmLabel: string;
  codes: readonly HomeReason[];
  icon: LucideIcon;
  run: (code: HomeReason) => Promise<unknown>;
  onDone: () => void | Promise<void>;
  testId: string;
  variant?: "outline" | "destructive";
}) {
  const t = useTranslations("home.action");
  const reasonText = useReasonText();
  const problemText = useHomeProblemText();
  const [open, setOpen] = useState(false);
  const act = useMutation({
    gcTime: 0,
    mutationFn: run,
    onSuccess: async () => {
      await onDone();
      setOpen(false);
    },
  });
  const Icon = icon;
  return (
    <>
      <Button type="button" variant={variant} onClick={() => setOpen(true)} data-testid={testId}>
        <Icon aria-hidden />
        {label}
      </Button>
      {open ? (
        <LessonReasonDialog
          title={title}
          {...(description ? { description } : {})}
          confirmLabel={confirmLabel}
          reasonLabel={t("reason")}
          codes={codes}
          codeText={reasonText}
          icon={icon}
          pending={act.isPending}
          error={act.isError ? problemText(act.error, t("failed")) : null}
          onSubmit={(code) => act.mutate(code)}
          onClose={() => {
            act.reset();
            setOpen(false);
          }}
        />
      ) : null}
    </>
  );
}

/** A plain refusal under a button that is not a dialog (accept, propose, complete). */
export function InlineProblem({ error, fallback, testId }: { error: unknown; fallback: string; testId: string }) {
  const problemText = useHomeProblemText();
  return (
    <p role="alert" className="text-sm font-medium text-destructive" data-testid={testId}>
      {problemText(error, fallback)}
    </p>
  );
}
