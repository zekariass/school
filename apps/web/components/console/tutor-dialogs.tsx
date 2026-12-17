"use client";

import { CalendarCheckIcon, GraduationCapIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { LIMITS, REASON_CODES, type ReasonCode } from "@/lib/tutors/types";
import { parseIssueDate } from "@/lib/tutors/view";
import { FormField } from "./form-field";

/**
 * Accepting a document of a requirement with a validity period (a police clearance): the reviewer enters the issue date printed on
 * it, and it counts for the requirement's months from that date. The date is typed here and goes nowhere but the one request; the
 * API refuses a future date and one that has already expired and says so.
 */
export function IssueDateDialog({
  months,
  pending,
  error,
  onSubmit,
  onClose,
}: {
  months: number;
  pending: boolean;
  error: string | null;
  onSubmit: (issuedOn: string) => void;
  onClose: () => void;
}) {
  const t = useTranslations("console.tutors");
  const [value, setValue] = useState("");
  const [showErrors, setShowErrors] = useState(false);
  const issuedOn = parseIssueDate(value);
  return (
    <FormDialog
      icon={CalendarCheckIcon}
      title={t("item.issueTitle")}
      description={t("item.issueBody", { months })}
      submitLabel={t("item.issueAccept")}
      pending={pending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (issuedOn) onSubmit(issuedOn);
      }}
    >
      <FormField label={t("item.issueLabel")} error={showErrors && !issuedOn ? t("item.issueRequired") : null}>
        {(props) => <Input {...props} type="date" value={value} onChange={(e) => setValue(e.target.value)} data-testid="tutor-issue-date" />}
      </FormField>
    </FormDialog>
  );
}

/**
 * One decision of a tutor reviewer: a reason code from the API's list (never free text that a tutor could read), and,
 * for a decision on a request, an internal note that only reviewers see. Everything typed stays in this dialog's state
 * and goes nowhere but the one request.
 */
export function ReasonDialog<C extends string = ReasonCode>({
  title,
  description,
  confirmLabel,
  showReason = true,
  reasonRequired = true,
  withNote = false,
  codes = REASON_CODES as readonly string[] as readonly C[],
  reasonKey = "reason",
  icon = GraduationCapIcon,
  pending,
  error,
  onSubmit,
  onClose,
}: {
  title: string;
  description: string;
  confirmLabel: string;
  /** False for a decision that needs no reason (VERIFY, an approval). */
  showReason?: boolean;
  reasonRequired?: boolean;
  withNote?: boolean;
  /** The codes to choose from (the listing's by default) and the catalog branch that names them (`console.tutors.<reasonKey>.<CODE>`). */
  codes?: readonly C[];
  reasonKey?: string;
  icon?: LucideIcon;
  pending: boolean;
  error: string | null;
  onSubmit: (reasonCode: C | "", note: string) => void;
  onClose: () => void;
}) {
  const t = useTranslations("console.tutors");
  const [reason, setReason] = useState<C | "">("");
  const [note, setNote] = useState("");
  const [showErrors, setShowErrors] = useState(false);
  const noteTooLong = note.trim().length > LIMITS.note;
  const reasonMissing = showReason && reasonRequired && !reason;

  return (
    <FormDialog
      icon={icon}
      title={title}
      description={description}
      submitLabel={confirmLabel}
      pending={pending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (reasonMissing || noteTooLong) return;
        onSubmit(showReason ? reason : "", withNote ? note : "");
      }}
    >
      {showReason ? (
        <FormField label={t("reasonLabel")} error={showErrors && reasonMissing ? t("reasonRequired") : null}>
          {(props) => (
            <Select value={reason} onValueChange={(value) => setReason(value as C)}>
              <SelectTrigger {...props} className="w-full" data-testid="tutor-reason-select">
                <SelectValue placeholder={t("reasonChoose")} />
              </SelectTrigger>
              <SelectContent>
                {codes.map((code) => (
                  <SelectItem key={code} value={code}>
                    {t(`${reasonKey}.${code}` as Parameters<typeof t>[0])}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>
      ) : null}
      {withNote ? (
        <FormField
          label={t("decide.note")}
          hint={t("decide.noteHint", { count: note.trim().length, max: LIMITS.note })}
          error={noteTooLong ? t("decide.noteTooLong") : null}
        >
          {(props) => <Textarea {...props} rows={3} value={note} onChange={(e) => setNote(e.target.value)} />}
        </FormField>
      ) : null}
    </FormDialog>
  );
}
