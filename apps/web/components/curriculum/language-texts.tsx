"use client";

import { PlusIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { languageLabel } from "@school/i18n/locales";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { useLanguages } from "./use-curriculum";

/**
 * One input per language for a text the API keeps as a language-to-text map (names, titles, descriptions of curriculum
 * content). The languages shown are those the text already has plus `defaults` (the ones the rest of the version uses); more
 * come from the platform's enabled languages (reference data), never from a list in code.
 */
export function LanguageTexts({
  label,
  values,
  onChange,
  defaults,
  max,
  error,
  multiline,
}: {
  /** Builds a field's label from the language's name, e.g. "Name ({language})". */
  label: (language: string) => string;
  values: Readonly<Record<string, string>>;
  onChange: (next: Record<string, string>) => void;
  defaults: readonly string[];
  max: number;
  error?: string | null;
  multiline?: boolean;
}) {
  const t = useTranslations("console.curriculum.texts");
  const locale = useLocale();
  const languages = useLanguages();
  const [added, setAdded] = useState<string[]>([]);
  const [pick, setPick] = useState("");

  const active: string[] = [];
  for (const code of [...Object.keys(values), ...defaults, ...added]) if (!active.includes(code)) active.push(code);
  const addable = (languages.data ?? []).filter((l) => !active.includes(l.code));

  return (
    <div className="flex flex-col gap-3">
      {active.map((code, index) => (
        <FormField key={code} label={label(languageLabel(code, locale))} error={index === 0 ? error : null}>
          {(props) =>
            multiline ? (
              <Textarea {...props} rows={3} value={values[code] ?? ""} maxLength={max} lang={code} dir="auto" onChange={(e) => onChange({ ...values, [code]: e.target.value })} />
            ) : (
              <Input {...props} value={values[code] ?? ""} maxLength={max} lang={code} dir="auto" onChange={(e) => onChange({ ...values, [code]: e.target.value })} />
            )
          }
        </FormField>
      ))}
      {addable.length > 0 ? (
        <div className="flex flex-wrap items-end gap-2">
          <SelectField
            label={t("addLanguage")}
            value={pick}
            onChange={setPick}
            options={addable.map((l) => ({ value: l.code, label: languageLabel(l.code, locale) }))}
            placeholder={t("chooseLanguage")}
            className="min-w-48 flex-1"
          />
          <Button
            type="button"
            variant="outline"
            className="min-h-11"
            disabled={!pick}
            onClick={() => {
              setAdded([...added, pick]);
              setPick("");
            }}
          >
            <PlusIcon aria-hidden />
            {t("add")}
          </Button>
        </div>
      ) : null}
    </div>
  );
}
