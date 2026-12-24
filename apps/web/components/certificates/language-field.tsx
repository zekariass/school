"use client";

import { useLocale, useTranslations } from "next-intl";
import { languageLabel } from "@school/i18n/locales";
import { SelectField } from "@/components/school/fields";

/** The languages a certificate may be printed in (the school's content languages, from the API), named in the screen's language. */
export function CertificateLanguageField({
  languages,
  value,
  onChange,
  disabled,
  className,
}: {
  languages: readonly string[];
  value: string;
  onChange: (language: string) => void;
  disabled?: boolean;
  className?: string;
}) {
  const t = useTranslations("school.certificates.print");
  const locale = useLocale();
  return (
    <SelectField
      label={t("language")}
      hint={t("languageHint")}
      value={value}
      onChange={onChange}
      disabled={disabled}
      className={className}
      options={languages.map((code) => ({ value: code, label: languageLabel(code, locale) }))}
    />
  );
}
