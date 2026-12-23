"use client";

import { useLocale, useTranslations } from "next-intl";
import { SelectField } from "@/components/school/fields";
import { pickText } from "@/lib/curriculum/text";
import { defaultTemplate } from "@/lib/lesson-plans/plan";
import type { Level } from "@/lib/lesson-plans/types";
import { SampleNotice } from "./badges";
import { useTemplates } from "./use-lesson-plans";
import { Notice } from "@/components/ui/notice";

/**
 * Which format a new plan is written against: the templates the API offers the school for the level, its default first
 * chosen. Names come from the data; a sample is named as such and explained below the choice.
 */
export function TemplateChoice({ level, value, onChange }: { level: Level; value: string; onChange: (value: string) => void }) {
  const t = useTranslations("school.lessonPlans.create");
  const locale = useLocale();
  const templates = useTemplates(level);
  const fallback = defaultTemplate(templates.data);
  const chosen = templates.data?.find((template) => template.id === value) ?? fallback;

  if (templates.data && templates.data.length === 0) {
    return (
      <Notice tone="neutral" role="status">
        {t("noTemplate")}
      </Notice>
    );
  }
  return (
    <div className="flex flex-col gap-2">
      <SelectField
        label={t("template")}
        value={value || fallback?.id || ""}
        onChange={onChange}
        disabled={!templates.data}
        placeholder={t("templateLoading")}
        options={(templates.data ?? []).map((template) => ({
          value: template.id,
          label: template.sample ? t("sampleOption", { name: pickText(template.name, locale) }) : pickText(template.name, locale),
        }))}
      />
      {chosen?.sample ? <SampleNotice /> : null}
    </div>
  );
}
