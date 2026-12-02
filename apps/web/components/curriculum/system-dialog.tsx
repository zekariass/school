"use client";

import { LandmarkIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage, hasProblemCode } from "@/lib/console/errors";
import { ck, createSystem, updateSystem } from "@/lib/curriculum/queries";
import { pickText } from "@/lib/curriculum/text";
import { LIMITS, type EducationSystemDetail } from "@/lib/curriculum/types";
import { systemCodeValid } from "@/lib/curriculum/versions";
import { useCountries } from "./use-curriculum";
import { useCurriculumSubmit } from "./use-submit";

/**
 * Create an education system (its code never changes) or edit one (name, description, active). A system is reference data:
 * the one country it belongs to, or none for an international one. 409 means somebody else changed it first.
 */
export function SystemDialog({ system, onClose }: { system?: EducationSystemDetail; onClose: () => void }) {
  const t = useTranslations("console.curriculum.system");
  const locale = useLocale();
  const countries = useCountries();
  const [code, setCode] = useState("");
  const [name, setName] = useState(system?.name ?? "");
  const [description, setDescription] = useState(system?.description ?? "");
  const [country, setCountry] = useState(system?.countryCode ?? "");
  const [active, setActive] = useState(system?.active ?? true);
  const [showErrors, setShowErrors] = useState(false);

  const nameProblem = name.trim() === "" ? t("nameRequired") : [...name.trim()].length > LIMITS.systemName ? t("nameTooLong") : null;
  const codeProblem = system ? null : code === "" ? t("codeRequired") : !systemCodeValid(code) ? t("codeInvalid") : null;
  const descriptionProblem = [...description.trim()].length > LIMITS.description ? t("descriptionTooLong") : null;

  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) =>
      system
        ? updateSystem(system.id, { name: name.trim(), description: description.trim(), active, expectedVersion: system.rowVersion })
        : createSystem({ code, name: name.trim(), ...(description.trim() ? { description: description.trim() } : {}), ...(country ? { countryCode: country } : {}) }, key),
    invalidate: [ck.systems, ck.versionsAll],
    successMessage: system ? t("updated") : t("created"),
    onSuccess: onClose,
  });

  return (
    <FormDialog
      icon={LandmarkIcon}
      title={system ? t("editTitle") : t("createTitle")}
      description={t("help")}
      pending={save.isPending}
      error={save.isError ? (hasProblemCode(save.error, "curriculum.version_conflict") ? t("conflict") : errorMessage(save.error, t("failed"))) : null}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (nameProblem || codeProblem || descriptionProblem) return;
        save.mutate();
      }}
    >
      {system ? null : (
        <FormField label={t("code")} hint={t("codeHint")} error={showErrors ? codeProblem : null}>
          {(props) => <Input {...props} value={code} maxLength={LIMITS.code} onChange={(e) => setCode(e.target.value.toUpperCase())} autoComplete="off" />}
        </FormField>
      )}
      <FormField label={t("name")} error={showErrors ? nameProblem : null}>
        {(props) => <Input {...props} value={name} maxLength={LIMITS.systemName} onChange={(e) => setName(e.target.value)} />}
      </FormField>
      <FormField label={t("description")} error={showErrors ? descriptionProblem : null}>
        {(props) => <Textarea {...props} rows={3} value={description} maxLength={LIMITS.description} onChange={(e) => setDescription(e.target.value)} />}
      </FormField>
      {system ? (
        <CheckboxField label={t("active")} hint={t("activeHint")} checked={active} onChange={setActive} />
      ) : (
        <SelectField
          label={t("country")}
          hint={t("countryHint")}
          value={country}
          onChange={setCountry}
          noneLabel={t("international")}
          options={(countries.data ?? []).map((c) => ({ value: c.code, label: pickText(c.nameI18n, locale) || c.code }))}
        />
      )}
    </FormDialog>
  );
}
