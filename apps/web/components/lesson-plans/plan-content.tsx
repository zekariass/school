"use client";

import { useLocale, useTranslations } from "next-intl";
import { pickText } from "@/lib/curriculum/text";
import { activitiesOf, textOf, totalMinutes, type Content } from "@/lib/lesson-plans/content";
import type { TemplateField } from "@/lib/lesson-plans/types";

/**
 * A plan's content laid out as its template says: the sections in the template's order, each with its heading in the viewer's
 * language. Plain text only (React escapes it; no links, no markup). An empty section says it is empty, and a required one
 * says that a submission needs it.
 */
export function PlanContentView({ fields, content }: { fields: readonly TemplateField[]; content: Content }) {
  const t = useTranslations("school.lessonPlans.content");
  const locale = useLocale();
  return (
    <dl className="flex flex-col gap-5 rounded-3xl border bg-card p-5 shadow-xs sm:p-6" data-testid="lesson-plan-content">
      {fields.map((field) => {
        const rows = field.type === "ACTIVITIES" ? activitiesOf(content[field.key]) : [];
        const text = field.type === "ACTIVITIES" ? "" : textOf(content[field.key]);
        const empty = rows.length === 0 && !text;
        const total = totalMinutes(rows);
        return (
          <div key={field.key} className="flex flex-col gap-1.5" data-testid={`lesson-plan-section-${field.key}`}>
            <dt className="font-bold">{pickText(field.label, locale)}</dt>
            <dd className="text-sm">
              {empty ? (
                <span className="text-muted-foreground">{field.required ? t("emptyRequired") : t("empty")}</span>
              ) : field.type === "ACTIVITIES" ? (
                <>
                  <ol className="flex flex-col gap-1.5">
                    {rows.map((row, index) => (
                      <li key={index} className="flex flex-wrap items-start justify-between gap-2 rounded-xl border p-2.5">
                        <span className="min-w-0 flex-1 break-words whitespace-pre-wrap">{row.description}</span>
                        {row.minutes === undefined ? null : <span className="text-muted-foreground">{t("minutes", { count: row.minutes })}</span>}
                      </li>
                    ))}
                  </ol>
                  {total > 0 ? <p className="pt-1.5 text-muted-foreground">{t("totalMinutes", { count: total })}</p> : null}
                </>
              ) : (
                <p className="break-words whitespace-pre-wrap">{text}</p>
              )}
            </dd>
          </div>
        );
      })}
    </dl>
  );
}
