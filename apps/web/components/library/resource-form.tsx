"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LibraryBigIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { languageLabel } from "@school/i18n/locales";
import { FormField } from "@/components/console/form-field";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import {
  allowedMimeTypesFor,
  buildCreateBody,
  buildUpdateBody,
  formFromResource,
  formProblems,
  hasChanges,
  initialForm,
  MAX_DESCRIPTION,
  MAX_ISBN,
  MAX_LICENSE_DETAILS,
  MAX_SHORT,
  MAX_TITLE,
  needsRightsAgain,
  submissionFingerprint,
  withType,
  type FormProblem,
  type ResourceFormState,
} from "@/lib/library/form";
import { createResource, lk, updateResource } from "@/lib/library/queries";
import type { LibraryCapabilities, LibraryResource } from "@/lib/library/types";
import { categoryOptions, KNOWN_LICENSES, KNOWN_TYPES, LINK_ONLY_TYPES } from "@/lib/library/view";
import { cn } from "@/lib/utils";
import { LibraryFileField } from "./file-field";
import { useCategories, useGrades, useSubjects } from "./use-library";
import { ChipCheck } from "@/components/ui/chip";

export type ResourceFormMode = { kind: "create" } | { kind: "edit"; resource: LibraryResource };

/**
 * A new resource (saved as a draft: publishing is its own step on the resource's page) or the edit of one. A type that is only
 * ever a link (a video, a web page) takes an address; the others take one uploaded file or a link. The rights attestation is
 * a checkbox with the wording of spec section 35; a published resource asks for it again when its file, link or licence
 * changes. Everything the API refuses comes back as its own sentence and the form keeps what was typed.
 */
export function ResourceFormDialog({
  schoolId,
  capabilities,
  mode,
  onClose,
  onDone,
}: {
  schoolId: string;
  capabilities: LibraryCapabilities;
  mode: ResourceFormMode;
  onClose: () => void;
  onDone?: (resource: LibraryResource) => void;
}) {
  const t = useTranslations("school.library.form");
  const tp = useTranslations("school.library.problems");
  const tt = useTranslations("school.library.types");
  const tl = useTranslations("school.library.licenses");
  const locale = useLocale();
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const editing = mode.kind === "edit";
  const resource = mode.kind === "edit" ? mode.resource : undefined;
  const [state, setState] = useState<ResourceFormState>(() => (resource ? formFromResource(resource) : initialForm(capabilities)));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);

  const grades = useGrades(schoolId);
  const subjects = useSubjects(schoolId);
  const categories = useCategories(schoolId);
  const set = (patch: Partial<ResourceFormState>) => setState((prev) => ({ ...prev, ...patch }));
  const problems = formProblems(state, capabilities, resource);
  const problemText = (p: FormProblem) => tp(p, { max: p === "titleTooLong" ? MAX_TITLE : p === "descriptionTooLong" ? MAX_DESCRIPTION : MAX_SHORT });
  const fieldError = (...which: FormProblem[]) => {
    const found = showProblems ? problems.find((p) => which.includes(p)) : undefined;
    return found ? problemText(found) : null;
  };

  const types = (capabilities.resourceTypes.length > 0 ? capabilities.resourceTypes : [...KNOWN_TYPES]) as string[];
  const licenses = (capabilities.licenseTypes.length > 0 ? capabilities.licenseTypes : [...KNOWN_LICENSES]) as string[];
  const linkOnly = LINK_ONLY_TYPES.includes(state.resourceType);
  const openLicense = capabilities.openLicenseTypes.includes(state.licenseType);
  const rightsAgain = resource ? needsRightsAgain(state, resource) : false;

  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (!resource) {
        const body = buildCreateBody(state, capabilities.canManage);
        const fingerprint = submissionFingerprint(body);
        if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
        return createResource(schoolId, body, key.current.key);
      }
      const body = buildUpdateBody(state, resource);
      if (!hasChanges(body)) return resource;
      return updateResource(schoolId, resource.id, body);
    },
    onSuccess: async (saved) => {
      key.current = null;
      toast.success(t(editing ? "saved" : "created"));
      await queryClient.invalidateQueries({ queryKey: lk.all });
      onDone?.(saved);
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  function submit() {
    setError(null);
    if (problems.length > 0) {
      setShowProblems(true);
      return;
    }
    save.mutate();
  }

  const gradeOptions = (grades.data ?? []).filter((g) => g.active || g.id === state.gradeLevelId).map((g) => ({ value: g.id, label: g.name }));
  const subjectOptions = (subjects.data ?? []).filter((s) => s.active || s.id === state.subjectId).map((s) => ({ value: s.id, label: s.name }));
  const categoryChoices = categoryOptions(categories.data, locale).map((c) => ({ value: c.id, label: `${"– ".repeat(c.depth)}${c.label}` }));
  const languageOptions = school.country.languageCodes.map((code) => ({ value: code, label: languageLabel(code, locale) }));

  return (
    <FormDialog
      title={t(editing ? "editTitle" : "newTitle")}
      description={t("help")}
      icon={LibraryBigIcon}
      submitLabel={editing ? t("save") : t("saveDraft")}
      pending={save.isPending}
      error={error}
      onSubmit={submit}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <div className="flex flex-col gap-4" data-testid="library-form">
        <FormField label={t("title")} error={fieldError("titleRequired", "titleTooLong")}>
          {(props) => <Input {...props} value={state.title} maxLength={MAX_TITLE} onChange={(e) => set({ title: e.target.value })} data-testid="library-title" />}
        </FormField>
        <SelectField
          label={t("type")}
          value={state.resourceType}
          onChange={(value) => setState((prev) => withType(prev, value))}
          options={types.map((code) => ({ value: code, label: (KNOWN_TYPES as readonly string[]).includes(code) ? tt(code as (typeof KNOWN_TYPES)[number]) : code }))}
          error={fieldError("typeRequired")}
        />
        <FormField label={t("description")} error={fieldError("descriptionTooLong")}>
          {(props) => <Textarea {...props} rows={4} value={state.description} onChange={(e) => set({ description: e.target.value })} data-testid="library-description" />}
        </FormField>

        {linkOnly ? null : (
          <fieldset className="flex flex-col gap-2">
            <legend className="mb-1 text-sm font-medium">{t("content")}</legend>
            <div className="flex flex-wrap gap-2" role="radiogroup" aria-label={t("content")}>
              {(["file", "link"] as const).map((mode) => (
                <button
                  key={mode}
                  type="button"
                  role="radio"
                  aria-checked={state.contentMode === mode}
                  onClick={() => set({ contentMode: mode })}
                  className={cn(
                    "inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-semibold outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background",
                    state.contentMode === mode ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed",
                  )}
                  data-testid={`library-content-${mode}`}
                >
                  <ChipCheck selected={state.contentMode === mode} />
                  {t(`content_${mode}`)}
                </button>
              ))}
            </div>
          </fieldset>
        )}
        {state.contentMode === "file" && !linkOnly ? (
          <LibraryFileField schoolId={schoolId} file={state.media} onChange={(media) => set({ media, downloadable: media ? state.downloadable : false })} allowedMimeTypes={allowedMimeTypesFor(state.resourceType)} />
        ) : (
          <FormField label={t("link")} hint={linkOnly ? t("linkOnlyHint") : t("linkHint")} error={fieldError("urlInvalid", "urlTooLong")}>
            {(props) => <Input {...props} type="url" inputMode="url" autoComplete="off" value={state.externalUrl} onChange={(e) => set({ externalUrl: e.target.value })} data-testid="library-link" />}
          </FormField>
        )}

        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label={t("license")}
            value={state.licenseType}
            onChange={(value) => set({ licenseType: value, downloadable: capabilities.openLicenseTypes.includes(value) ? state.downloadable : false })}
            options={licenses.map((code) => ({ value: code, label: (KNOWN_LICENSES as readonly string[]).includes(code) ? tl(code as (typeof KNOWN_LICENSES)[number]) : code }))}
          />
          <FormField label={t("licenseDetails")} hint={t("licenseDetailsHint")} error={fieldError("textTooLong")}>
            {(props) => <Input {...props} value={state.licenseDetails} maxLength={MAX_LICENSE_DETAILS} onChange={(e) => set({ licenseDetails: e.target.value })} />}
          </FormField>
        </div>

        {state.contentMode === "file" && !linkOnly ? (
          <CheckboxField
            label={t("downloadable")}
            hint={openLicense ? t("downloadableHint") : t("downloadableNeedsOpen")}
            checked={state.downloadable}
            disabled={!openLicense || !state.media}
            onChange={(downloadable) => set({ downloadable })}
          />
        ) : null}
        {fieldError("downloadNeedsOpenLicense", "downloadNeedsFile") ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {fieldError("downloadNeedsOpenLicense", "downloadNeedsFile")}
          </p>
        ) : null}

        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField label={t("grade")} value={state.gradeLevelId} onChange={(value) => set({ gradeLevelId: value })} options={gradeOptions} noneLabel={t("none")} />
          <SelectField label={t("subject")} value={state.subjectId} onChange={(value) => set({ subjectId: value })} options={subjectOptions} noneLabel={t("none")} />
          <SelectField label={t("category")} value={state.categoryId} onChange={(value) => set({ categoryId: value })} options={categoryChoices} noneLabel={t("none")} />
          <SelectField label={t("language")} value={state.languageCode} onChange={(value) => set({ languageCode: value })} options={languageOptions} noneLabel={t("none")} />
          <FormField label={t("author")} error={fieldError("textTooLong")}>
            {(props) => <Input {...props} value={state.authorName} maxLength={MAX_SHORT} onChange={(e) => set({ authorName: e.target.value })} />}
          </FormField>
          <FormField label={t("publisher")}>{(props) => <Input {...props} value={state.publisher} maxLength={MAX_SHORT} onChange={(e) => set({ publisher: e.target.value })} />}</FormField>
          {state.resourceType === "BOOK" ? (
            <FormField label={t("isbn")}>{(props) => <Input {...props} value={state.isbn} maxLength={MAX_ISBN} onChange={(e) => set({ isbn: e.target.value })} />}</FormField>
          ) : null}
          {capabilities.canManage && !editing ? (
            <SelectField
              label={t("owner")}
              value={state.ownerType}
              onChange={(value) => set({ ownerType: value === "SCHOOL" ? "SCHOOL" : "TEACHER" })}
              options={[
                { value: "TEACHER", label: t("ownerMine") },
                { value: "SCHOOL", label: t("ownerSchool") },
              ]}
              hint={t("ownerHint")}
            />
          ) : null}
        </div>

        <div className={cn("rounded-lg border p-3", rightsAgain && "border-primary")} data-testid="library-rights">
          <p className="text-sm font-semibold">{t("rightsTitle")}</p>
          <CheckboxField
            label={t("rights")}
            hint={editing && resource?.rightsConfirmed && !rightsAgain ? t("rightsAlready") : rightsAgain ? t("rightsAgain") : t("rightsHint")}
            checked={state.rightsConfirmed}
            onChange={(rightsConfirmed) => set({ rightsConfirmed })}
          />
          {fieldError("rightsRequired") ? (
            <p role="alert" className="ps-8 text-sm font-medium text-destructive">
              {fieldError("rightsRequired")}
            </p>
          ) : null}
        </div>
      </div>
    </FormDialog>
  );
}
