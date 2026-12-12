"use client";

import { CalendarClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useDisplayPlace } from "@/components/display-context";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { localToInstant } from "@/lib/feed/schedule";
import { RESCHEDULE_REASONS, checkReschedule, lengthOf, type RescheduleReasonCode } from "@/lib/lessons/ops";

/** The time zone times are picked in when the place is unknown (never the browser's). */
const FALLBACK_ZONE = "UTC";

/**
 * Operations move a CONFIRMED lesson to another start of the same length (`POST .../bookings/{id}/reschedule`). The new start is picked
 * on the wall clock of the display place's zone (named in the dialog, never the browser's); the length is the lesson's own and cannot be
 * changed; the reason is from a closed list. Whether the time is one the tutor offers and is free is the API's answer, shown inline in
 * its words. What is picked lives in this dialog's state only.
 */
export function RescheduleDialog({
  booking,
  pending,
  error,
  onSubmit,
  onClose,
}: {
  booking: { startsAt?: string | undefined; endsAt?: string | undefined };
  pending: boolean;
  error: string | null;
  onSubmit: (body: { startsAt: string; durationMinutes: number; reasonCode: RescheduleReasonCode }) => void;
  onClose: () => void;
}) {
  const t = useTranslations("lessons.ops.detail");
  const tr = useTranslations("lessons.reasons.reschedule");
  const zone = useDisplayPlace()?.timeZone ?? FALLBACK_ZONE;
  const [local, setLocal] = useState("");
  const [code, setCode] = useState<RescheduleReasonCode | "">("");
  const [shown, setShown] = useState(false);
  const check = checkReschedule(local, zone, booking, new Date(), localToInstant);
  const minutes = lengthOf(booking);

  return (
    <FormDialog
      icon={CalendarClockIcon}
      title={t("moveTitle")}
      description={t("moveBody")}
      submitLabel={t("moveConfirm")}
      pending={pending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        setShown(true);
        if (code && check.ok) onSubmit({ ...check.body, reasonCode: code });
      }}
    >
      <FormField label={t("moveStart")} hint={t("moveZone", { zone })} error={shown && !check.ok ? t(`moveProblems.${check.reason}`) : null}>
        {(props) => <Input {...props} type="datetime-local" value={local} onChange={(event) => setLocal(event.target.value)} data-testid="move-start" />}
      </FormField>
      {minutes !== null ? (
        <p className="text-sm text-muted-foreground" data-testid="move-length">
          {t("moveLength", { minutes })}
        </p>
      ) : null}
      <FormField label={t("reason")} error={shown && !code ? t("moveReasonRequired") : null}>
        {(props) => (
          <Select value={code} onValueChange={(value) => setCode(value as RescheduleReasonCode)}>
            <SelectTrigger {...props} className="w-full" data-testid="reason-select">
              <SelectValue placeholder={t("moveChoose")} />
            </SelectTrigger>
            <SelectContent>
              {RESCHEDULE_REASONS.map((option) => (
                <SelectItem key={option} value={option}>
                  {tr(option)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
    </FormDialog>
  );
}
