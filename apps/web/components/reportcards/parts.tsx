"use client";

import { languageLabel } from "@school/i18n/locales";
import { useLocale, useTranslations } from "next-intl";
import { SelectField } from "@/components/school/fields";
import { Badge } from "@/components/ui/badge";
import type { DocumentStatus, DocumentTemplate, DocumentType } from "@/lib/reportcards/queries";

export function StatusBadge({ status }: { status: DocumentStatus }) {
  const t = useTranslations("school.reportcards.status");
  const variant = status === "ISSUED" ? "default" : status === "REVOKED" ? "destructive" : status === "PENDING_SIGNATURE" ? "secondary" : "outline";
  return <Badge variant={variant}>{t(status)}</Badge>;
}

/** Template and print language of a new document. An empty value leaves the choice to the API (its default). */
export function PrintChoices({
  type,
  templates,
  languages,
  templateId,
  language,
  onTemplate,
  onLanguage,
}: {
  type: DocumentType;
  templates: readonly DocumentTemplate[];
  languages: readonly string[];
  templateId: string;
  language: string;
  onTemplate: (id: string) => void;
  onLanguage: (code: string) => void;
}) {
  const t = useTranslations("school.reportcards.print");
  const locale = useLocale();
  return (
    <div className="grid gap-3 sm:grid-cols-2">
      <SelectField
        label={t("template")}
        value={templateId}
        onChange={onTemplate}
        noneLabel={t("default")}
        options={templates.filter((x) => x.documentType === type).map((x) => ({ value: x.id, label: x.name }))}
      />
      <SelectField label={t("language")} value={language} onChange={onLanguage} noneLabel={t("default")} options={languages.map((code) => ({ value: code, label: languageLabel(code, locale) }))} />
    </div>
  );
}
