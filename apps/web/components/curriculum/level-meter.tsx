import { useTranslations } from "next-intl";
import { filledSteps } from "@/lib/curriculum/mastery";
import { MASTERY_LEVELS } from "@/lib/curriculum/types";
import { cn } from "@/lib/utils";

/**
 * Where a student stands on an objective: five steps, as many filled as the level reached, and always the level in words
 * (colour and shape are decoration, never the only signal). Only theme tokens.
 */
export function LevelMeter({ level }: { level: string }) {
  const t = useTranslations("school.curriculum.level");
  const known = (MASTERY_LEVELS as readonly string[]).includes(level);
  const filled = filledSteps(level);
  return (
    <span className="inline-flex items-center gap-2" data-level={level}>
      <span aria-hidden className="inline-flex gap-0.5">
        {MASTERY_LEVELS.slice(1).map((step, index) => (
          <span key={step} className={cn("h-2 w-4 rounded-full", index < filled ? "bg-primary" : "bg-muted")} />
        ))}
      </span>
      <span className="text-sm font-semibold">{known ? t(level as (typeof MASTERY_LEVELS)[number]) : level}</span>
    </span>
  );
}
