"use client";

import { WandSparklesIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import {
  DEFAULT_GENERATE_FORM,
  EXISTING_CHOICES,
  MAX_TIME_LIMIT_SECONDS,
  MIN_TIME_LIMIT_SECONDS,
  generateRequest,
  validateGenerateForm,
  type GenerateForm,
} from "@/lib/timetable/generator";
import { startGeneration, tk, type GenerationJob, type Version } from "@/lib/timetable/queries";

/**
 * Starts the generator on a DRAFT: what happens to the lessons already there, the longest the search may run, and whether
 * Saturday is a working day. The run happens in the background (the panel follows it); the API checks every limit again and
 * answers 409 when another run of the school is still going.
 */
export function GenerateDialog({ version, onStarted, onClose }: { version: Version; onStarted: (job: GenerationJob) => void; onClose: () => void }) {
  const t = useTranslations("school.timetable.generator.dialog");
  const tv = useTranslations("school.timetable.generator.validation");
  const { school } = useSchool();
  const [form, setForm] = useState<GenerateForm>(DEFAULT_GENERATE_FORM);
  const [shown, setShown] = useState(false);
  const start = useSubmit({
    mutationFn: (_: void, key) => startGeneration(school.id, version.id, generateRequest(form), key),
    invalidate: [tk.generationJobs(school.id, version.id)],
    successMessage: t("started"),
    errorFallback: t("startFailed"),
    toastOnError: false,
    onSuccess: (job) => onStarted(job),
  });
  const problem = validateGenerateForm(form);
  return (
    <FormDialog
      title={t("title")}
      description={t("hint")}
      icon={WandSparklesIcon}
      submitLabel={t("start")}
      pending={start.isPending}
      error={start.isError ? errorMessage(start.error, t("startFailed")) : null}
      onSubmit={() => {
        setShown(true);
        if (!problem) start.mutate();
      }}
      onClose={onClose}
    >
      <SelectField
        label={t("existing")}
        value={form.existing}
        onChange={(v) => setForm((f) => ({ ...f, existing: v as GenerateForm["existing"] }))}
        options={EXISTING_CHOICES.map((value) => ({ value, label: t(`existingChoices.${value}`) }))}
        hint={t(`existingHints.${form.existing}`)}
      />
      <FormField
        label={t("timeLimit")}
        hint={t("timeLimitHint", { min: MIN_TIME_LIMIT_SECONDS, max: MAX_TIME_LIMIT_SECONDS })}
        error={shown && problem ? tv(problem) : null}
      >
        {(props) => (
          <Input
            {...props}
            type="text"
            inputMode="numeric"
            maxLength={3}
            value={form.timeLimit}
            onChange={(e) => setForm((f) => ({ ...f, timeLimit: e.target.value.replace(/\D/g, "") }))}
            className="max-w-32"
          />
        )}
      </FormField>
      <CheckboxField label={t("sixDays")} checked={form.sixDays} onChange={(sixDays) => setForm((f) => ({ ...f, sixDays }))} />
    </FormDialog>
  );
}
