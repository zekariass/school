"use client";

import { Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { UNPUBLISH_REASONS } from "@/lib/grading/view";
import type { UnpublishReason } from "@/lib/grading/types";

/**
 * Taking published results back (managers only): the reason is a code, kept in the audit log by the API (never a free text).
 * `pending` and `error` come from the mutation of the caller, which shows the API's sentence and keeps this dialog open.
 */
export function UnpublishDialog({
  title,
  description,
  pending,
  error,
  onConfirm,
  onClose,
}: {
  title: string;
  description: string;
  pending: boolean;
  error: string | null;
  onConfirm: (reason: UnpublishReason) => void;
  onClose: () => void;
}) {
  const t = useTranslations("school.grading.unpublish");
  const [reason, setReason] = useState<UnpublishReason>("CORRECTION");
  return (
    <FormDialog title={title} description={description} icon={Undo2Icon} submitLabel={t("confirm")} pending={pending} error={error} onSubmit={() => onConfirm(reason)} onClose={onClose}>
      <SelectField
        label={t("reason")}
        value={reason}
        onChange={(value) => setReason(value as UnpublishReason)}
        options={UNPUBLISH_REASONS.map((value) => ({ value, label: t(`reasons.${value}`) }))}
        hint={t("reasonHint")}
      />
    </FormDialog>
  );
}
