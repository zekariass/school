"use client";

import { type LucideIcon, TriangleAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";

/**
 * One decision with a reason from a closed list (a cancellation, a dispute, a refund, a dispute decision) and, where `noteMax`
 * is given, an optional note of at most that many characters. What is typed lives in this dialog's state only and goes
 * nowhere but the one request; the API's refusal is shown inline in its own words (`error`).
 */
export function LessonReasonDialog<C extends string>({
  title,
  description,
  confirmLabel,
  reasonLabel,
  codes,
  codeText,
  noteMax,
  noteLabel,
  icon = TriangleAlertIcon,
  pending,
  error,
  onSubmit,
  onClose,
  cancelLabel,
}: {
  title: string;
  description?: string;
  confirmLabel: string;
  reasonLabel: string;
  codes: readonly C[];
  codeText: (code: C) => string;
  noteMax?: number;
  noteLabel?: string;
  icon?: LucideIcon;
  pending: boolean;
  error: string | null;
  onSubmit: (code: C, note: string) => void;
  onClose: () => void;
  cancelLabel?: string;
}) {
  const t = useTranslations("lessons.reasonDialog");
  const [code, setCode] = useState<C | "">("");
  const [note, setNote] = useState("");
  const [shown, setShown] = useState(false);
  const tooLong = noteMax !== undefined && [...note.trim()].length > noteMax;

  return (
    <FormDialog
      icon={icon}
      title={title}
      {...(description ? { description } : {})}
      submitLabel={confirmLabel}
      pending={pending}
      error={error}
      onClose={onClose}
      {...(cancelLabel ? { cancelLabel } : {})}
      onSubmit={() => {
        setShown(true);
        if (code && !tooLong) onSubmit(code, note.trim());
      }}
    >
      <FormField label={reasonLabel} error={shown && !code ? t("reasonRequired") : null}>
        {(props) => (
          <Select value={code} onValueChange={(value) => setCode(value as C)}>
            <SelectTrigger {...props} className="w-full" data-testid="reason-select">
              <SelectValue placeholder={t("choose")} />
            </SelectTrigger>
            <SelectContent>
              {codes.map((option) => (
                <SelectItem key={option} value={option}>
                  {codeText(option)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      {noteMax !== undefined ? (
        <FormField label={noteLabel ?? t("note")} hint={t("noteHint", { max: noteMax })} error={shown && tooLong ? t("noteTooLong", { max: noteMax }) : null}>
          {(props) => <Textarea {...props} value={note} maxLength={noteMax * 2} onChange={(event) => setNote(event.target.value)} />}
        </FormField>
      ) : null}
    </FormDialog>
  );
}
