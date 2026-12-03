"use client";

import type { LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { SelectField, type Option } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";

/**
 * A step the API takes only with a reason code (sending a marklist back, changing a plan whose marks are entered): the reason
 * is a code kept in the audit log, never free text. `pending` and `error` come from the caller's mutation.
 */
export function ReasonDialog<R extends string>({
  title,
  description,
  icon,
  submitLabel,
  options,
  pending,
  error,
  onConfirm,
  onClose,
}: {
  title: string;
  description: string;
  icon: LucideIcon;
  submitLabel: string;
  options: readonly (Option & { value: R })[];
  pending: boolean;
  error: string | null;
  onConfirm: (reason: R) => void;
  onClose: () => void;
}) {
  const t = useTranslations("school.grading.unpublish");
  const [reason, setReason] = useState<R>(options[0]!.value);
  return (
    <FormDialog title={title} description={description} icon={icon} submitLabel={submitLabel} pending={pending} error={error} onSubmit={() => onConfirm(reason)} onClose={onClose}>
      <SelectField label={t("reason")} value={reason} onChange={(v) => setReason(v as R)} options={options} hint={t("reasonHint")} />
    </FormDialog>
  );
}
