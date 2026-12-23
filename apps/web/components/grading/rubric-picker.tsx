"use client";

import { useTranslations } from "next-intl";
import { FormField } from "@/components/console/form-field";
import { Input } from "@/components/ui/input";
import { formatScore } from "@/lib/grading/entry";
import { rubricPreview, type RubricChoice } from "@/lib/grading/rubric-scoring";
import type { Rubric } from "@/lib/grading/types";
import { cn } from "@/lib/utils";
import { ChipCheck } from "@/components/ui/chip";

/**
 * One group of levels per criterion; the points shown are the level's own (the API computes the mark when it saves).
 * Used by the marking dialog of the gradebook and by the formal feedback of portfolios (which limits the comment).
 */
export function RubricPicker({
  rubric,
  choices,
  onChange,
  commentMaxLength,
}: {
  rubric: Rubric;
  choices: Record<string, RubricChoice>;
  onChange: (next: Record<string, RubricChoice>) => void;
  commentMaxLength?: number;
}) {
  const t = useTranslations("school.grading.mark");
  const preview = rubricPreview(rubric, choices);
  return (
    <div className="flex flex-col gap-4" data-testid="rubric-picker">
      {rubric.criteria.map((criterion) => (
        <fieldset key={criterion.id} className="flex flex-col gap-2 rounded-lg border p-3">
          <legend className="px-1 text-sm font-semibold">{criterion.title}</legend>
          {criterion.description ? <p className="text-sm text-muted-foreground">{criterion.description}</p> : null}
          <div role="radiogroup" aria-label={criterion.title} className="flex flex-wrap gap-2">
            {criterion.levels.map((level) => {
              const selected = choices[criterion.id]?.levelId === level.id;
              return (
                <button
                  key={level.id}
                  type="button"
                  role="radio"
                  aria-checked={selected}
                  onClick={() => onChange({ ...choices, [criterion.id]: { levelId: level.id, comment: choices[criterion.id]?.comment ?? "" } })}
                  data-testid="rubric-level"
                  className={cn("inline-flex min-h-11 items-center justify-start gap-2 rounded-md border-[1.5px] px-3 text-start text-sm", selected ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
                >
                  <ChipCheck selected={selected} />
                  <span className="font-semibold">{level.label}</span>
                  <span className="ms-2 tabular-nums">{t("points", { points: level.points })}</span>
                </button>
              );
            })}
          </div>
          <FormField label={t("criterionComment")}>
            {(props) => (
              <Input
                {...props}
                value={choices[criterion.id]?.comment ?? ""}
                maxLength={commentMaxLength}
                disabled={!choices[criterion.id]?.levelId}
                onChange={(e) => onChange({ ...choices, [criterion.id]: { levelId: choices[criterion.id]?.levelId ?? "", comment: e.target.value } })}
              />
            )}
          </FormField>
        </fieldset>
      ))}
      <p className="text-sm font-semibold" aria-live="polite" data-testid="rubric-preview">
        {t("preview", { score: formatScore(preview), max: rubric.maxPoints })}
      </p>
    </div>
  );
}
