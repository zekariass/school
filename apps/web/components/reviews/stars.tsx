"use client";

import { StarIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId } from "react";
import { filledStars } from "@/lib/reviews/rules";
import { RATINGS, type Rating } from "@/lib/reviews/types";
import { cn } from "@/lib/utils";

/**
 * Five stars for a rating or an average: one picture with a text alternative ("Rated 4 out of 5"), the stars themselves
 * `aria-hidden`. Whole stars only; the number next to it is the exact value. Theme colours only.
 */
export function StarRow({ value, size = "sm", className }: { value: number | undefined; size?: "sm" | "md"; className?: string }) {
  const t = useTranslations("reviews.stars");
  const full = filledStars(value);
  return (
    <span role="img" aria-label={t("rated", { rating: Math.round((value ?? 0) * 10) / 10 })} className={cn("inline-flex items-center gap-0.5", className)} data-stars={full}>
      {RATINGS.map((n) => (
        <StarIcon key={n} aria-hidden className={cn(size === "md" ? "size-5" : "size-4", n <= full ? "fill-warning-fill text-warning-fill" : "text-muted-foreground")} />
      ))}
    </span>
  );
}

/**
 * The rating picker: a radio group of five (native radios, so the arrow keys move between them and the screen reader says "3 of 5"),
 * each target at least 44 px. The stars up to the chosen one are full. `legend` names the group.
 */
export function StarPicker({ value, onChange, legend, error }: { value: Rating | undefined; onChange: (rating: Rating) => void; legend: string; error?: string | null }) {
  const t = useTranslations("reviews.stars");
  const name = useId();
  return (
    <fieldset className="flex flex-col gap-1.5" aria-describedby={error ? `${name}-error` : undefined} data-testid="star-picker">
      <legend className="mb-1.5 text-sm leading-none font-medium">{legend}</legend>
      <div className="flex items-center gap-1">
        {RATINGS.map((n) => (
          <label key={n} className="relative grid size-11 cursor-pointer place-items-center rounded-md has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-ring has-[:focus-visible]:ring-offset-2 has-[:focus-visible]:ring-offset-background">
            <input type="radio" name={name} value={n} checked={value === n} onChange={() => onChange(n)} className="peer sr-only" aria-label={t("option", { rating: n })} />
            <StarIcon aria-hidden className={cn("size-8 transition-colors motion-reduce:transition-none", value !== undefined && n <= value ? "fill-primary text-brand" : "text-muted-foreground")} />
          </label>
        ))}
      </div>
      {error ? (
        <p id={`${name}-error`} role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
    </fieldset>
  );
}
