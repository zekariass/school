"use client";

import { CopyPlusIcon, FilePlusIcon, PencilIcon, ArchiveIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { errorMessage, hasProblemCode } from "@/lib/console/errors";
import { ck, cloneVersion, createVersion, retireVersion, updateVersion } from "@/lib/curriculum/queries";
import { LIMITS, type EducationSystemDetail, type PlatformVersion } from "@/lib/curriculum/types";
import { hasChanges, isIsoDate, validateVersionForm, versionPatch, type DetailField, type VersionFormErrors, type VersionFormValues } from "@/lib/curriculum/versions";
import { useCurriculumSubmit } from "./use-submit";

const EMPTY: VersionFormValues = { name: "", versionLabel: "", effectiveFrom: "", effectiveTo: "", source: "", owner: "", license: "" };

function valuesOf(version: PlatformVersion): VersionFormValues {
  return {
    name: version.name,
    versionLabel: version.versionLabel,
    effectiveFrom: version.effectiveFrom,
    effectiveTo: version.effectiveTo ?? "",
    source: version.source ?? "",
    owner: version.owner ?? "",
    license: version.license ?? "",
  };
}

const ERROR_KEYS = { required: "required", tooLong: "tooLong", invalidDate: "invalidDate", endBeforeStart: "endBeforeStart" } as const;

/** The fields of a version, only those in `fields` (an ACTIVE version keeps name, provenance and the end date). */
function VersionFields({
  values,
  onChange,
  fields,
  errors,
}: {
  values: VersionFormValues;
  onChange: (next: VersionFormValues) => void;
  fields: readonly DetailField[];
  errors: VersionFormErrors;
}) {
  const t = useTranslations("console.curriculum.versionForm");
  const has = (f: DetailField) => fields.includes(f);
  const set = (key: keyof VersionFormValues) => (e: React.ChangeEvent<HTMLInputElement>) => onChange({ ...values, [key]: e.target.value });
  const error = (f: DetailField) => (errors[f] ? t(`errors.${ERROR_KEYS[errors[f]]}`) : null);
  return (
    <>
      {has("name") ? (
        <FormField label={t("name")} error={error("name")}>
          {(props) => <Input {...props} value={values.name} maxLength={LIMITS.versionName} onChange={set("name")} />}
        </FormField>
      ) : null}
      {has("versionLabel") ? (
        <FormField label={t("versionLabel")} hint={t("versionLabelHint")} error={error("versionLabel")}>
          {(props) => <Input {...props} value={values.versionLabel} maxLength={LIMITS.versionLabel} onChange={set("versionLabel")} />}
        </FormField>
      ) : null}
      {has("effectiveFrom") || has("effectiveTo") ? (
        <div className="grid gap-4 sm:grid-cols-2">
          {has("effectiveFrom") ? (
            <FormField label={t("effectiveFrom")} error={error("effectiveFrom")}>
              {(props) => <Input {...props} type="date" value={values.effectiveFrom} onChange={set("effectiveFrom")} />}
            </FormField>
          ) : null}
          {has("effectiveTo") ? (
            <FormField label={t("effectiveTo")} hint={t("effectiveToHint")} error={error("effectiveTo")}>
              {(props) => <Input {...props} type="date" value={values.effectiveTo} min={values.effectiveFrom || undefined} onChange={set("effectiveTo")} />}
            </FormField>
          ) : null}
        </div>
      ) : null}
      {has("source") ? (
        <FormField label={t("source")} hint={t("sourceHint")} error={error("source")}>
          {(props) => <Input {...props} value={values.source} maxLength={LIMITS.source} onChange={set("source")} />}
        </FormField>
      ) : null}
      {has("owner") ? (
        <FormField label={t("owner")} error={error("owner")}>
          {(props) => <Input {...props} value={values.owner} maxLength={LIMITS.owner} onChange={set("owner")} />}
        </FormField>
      ) : null}
      {has("license") ? (
        <FormField label={t("license")} hint={t("licenseHint")} error={error("license")}>
          {(props) => <Input {...props} value={values.license} maxLength={LIMITS.license} onChange={set("license")} />}
        </FormField>
      ) : null}
    </>
  );
}

const ALL: readonly DetailField[] = ["name", "versionLabel", "effectiveFrom", "effectiveTo", "source", "owner", "license"];

/** A new DRAFT version of an education system. */
export function CreateVersionDialog({ systems, initialSystemId, onCreated, onClose }: { systems: readonly EducationSystemDetail[]; initialSystemId?: string; onCreated: (id: string) => void; onClose: () => void }) {
  const t = useTranslations("console.curriculum.versionForm");
  const [systemId, setSystemId] = useState(initialSystemId ?? "");
  const [values, setValues] = useState<VersionFormValues>(EMPTY);
  const [showErrors, setShowErrors] = useState(false);
  const errors = validateVersionForm(values);
  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) => {
      const body: Parameters<typeof createVersion>[0] = {
        educationSystemId: systemId,
        name: values.name.trim(),
        versionLabel: values.versionLabel.trim(),
        effectiveFrom: values.effectiveFrom,
        ...(values.effectiveTo ? { effectiveTo: values.effectiveTo } : {}),
        ...(values.source.trim() ? { source: values.source.trim() } : {}),
        ...(values.owner.trim() ? { owner: values.owner.trim() } : {}),
        ...(values.license.trim() ? { license: values.license.trim() } : {}),
      };
      return createVersion(body, key);
    },
    invalidate: [ck.versionsAll, ck.systems],
    successMessage: t("created"),
    onSuccess: (version) => {
      onClose();
      onCreated(version.id);
    },
  });
  return (
    <FormDialog
      icon={FilePlusIcon}
      title={t("createTitle")}
      description={t("createHelp")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (!systemId || Object.keys(errors).length > 0) return;
        save.mutate();
      }}
      className="sm:max-w-xl"
    >
      <SelectField
        label={t("system")}
        value={systemId}
        onChange={setSystemId}
        placeholder={t("chooseSystem")}
        error={showErrors && !systemId ? t("errors.required") : null}
        options={systems.filter((s) => s.active).map((s) => ({ value: s.id, label: s.countryCode ? `${s.name} (${s.countryCode})` : s.name }))}
      />
      <VersionFields values={values} onChange={setValues} fields={ALL} errors={showErrors ? errors : {}} />
    </FormDialog>
  );
}

/** Edit a version's details: every field of a DRAFT, the name, provenance and end date of an ACTIVE one. */
export function EditVersionDialog({ version, fields, onClose }: { version: PlatformVersion; fields: readonly DetailField[]; onClose: () => void }) {
  const t = useTranslations("console.curriculum.versionForm");
  const [values, setValues] = useState<VersionFormValues>(() => valuesOf(version));
  const [showErrors, setShowErrors] = useState(false);
  const errors = validateVersionForm(values, fields);
  const patch = versionPatch(version, values, fields);
  const save = useCurriculumSubmit({
    mutationFn: async () => updateVersion(version.id, patch),
    invalidate: [ck.version(version.id), ck.versionsAll],
    successMessage: t("updated"),
    onSuccess: onClose,
  });
  return (
    <FormDialog
      icon={PencilIcon}
      title={t("editTitle")}
      description={fields.length < 7 ? t("editLimited") : t("editHelp")}
      pending={save.isPending}
      error={save.isError ? (hasProblemCode(save.error, "curriculum.version_conflict") ? t("conflict") : errorMessage(save.error, t("failed"))) : null}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (Object.keys(errors).length > 0) return;
        if (!hasChanges(patch)) return onClose();
        save.mutate();
      }}
      className="sm:max-w-xl"
    >
      <VersionFields values={values} onChange={setValues} fields={fields} errors={showErrors ? errors : {}} />
    </FormDialog>
  );
}

/** A new DRAFT copy (new ids) of a version of any status: the way a syllabus changes. */
export function CloneVersionDialog({ version, onCreated, onClose }: { version: PlatformVersion; onCreated: (id: string) => void; onClose: () => void }) {
  const t = useTranslations("console.curriculum.versionForm");
  const [values, setValues] = useState<VersionFormValues>({ ...EMPTY, name: version.name, effectiveFrom: "" });
  const [showErrors, setShowErrors] = useState(false);
  const errors = validateVersionForm(values, ["name", "versionLabel", "effectiveFrom", "effectiveTo"]);
  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) =>
      cloneVersion(
        version.id,
        {
          versionLabel: values.versionLabel.trim(),
          ...(values.name.trim() !== version.name ? { name: values.name.trim() } : {}),
          effectiveFrom: values.effectiveFrom,
          ...(values.effectiveTo ? { effectiveTo: values.effectiveTo } : {}),
        },
        key,
      ),
    invalidate: [ck.versionsAll, ck.systems],
    successMessage: t("cloned"),
    onSuccess: (copy) => {
      onClose();
      onCreated(copy.id);
    },
  });
  return (
    <FormDialog
      icon={CopyPlusIcon}
      title={t("cloneTitle")}
      description={t("cloneHelp", { label: version.versionLabel })}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (Object.keys(errors).length > 0) return;
        save.mutate();
      }}
    >
      <VersionFields values={values} onChange={setValues} fields={["name", "versionLabel", "effectiveFrom", "effectiveTo"]} errors={showErrors ? errors : {}} />
    </FormDialog>
  );
}

/** Retire an ACTIVE version: its effective window ends (today, or the date given) and it can be adopted no more. */
export function RetireVersionDialog({ version, onClose }: { version: PlatformVersion; onClose: () => void }) {
  const t = useTranslations("console.curriculum.retire");
  const [date, setDate] = useState("");
  const dateProblem = date && (!isIsoDate(date) || date < version.effectiveFrom) ? t("dateInvalid") : null;
  const save = useCurriculumSubmit({
    mutationFn: async () => retireVersion(version.id, date || undefined),
    invalidate: [ck.version(version.id), ck.versionsAll],
    successMessage: t("done"),
    onSuccess: onClose,
  });
  return (
    <FormDialog
      icon={ArchiveIcon}
      title={t("title", { label: version.versionLabel })}
      description={t("help")}
      submitLabel={t("confirm")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        if (dateProblem) return;
        save.mutate();
      }}
    >
      <FormField label={t("date")} hint={t("dateHint")} error={dateProblem}>
        {(props) => <Input {...props} type="date" value={date} min={version.effectiveFrom} onChange={(e) => setDate(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}
