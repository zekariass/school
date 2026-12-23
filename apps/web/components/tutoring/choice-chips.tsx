"use client";

import { cn } from "@/lib/utils";
import { ChipCheck } from "@/components/ui/chip";

/**
 * A few choices as pills ("Online", "At home"): one may be chosen, choosing it again clears it ("any"). A group of buttons with
 * `aria-pressed`, not radio inputs, so nothing here has a `name` and nothing can be submitted into an address.
 */
export function ChoiceChips({
  label,
  value,
  options,
  onChange,
}: {
  /** The group's accessible name (also drawn by the caller as the visible heading). */
  label: string;
  value: string;
  options: readonly { value: string; label: string }[];
  onChange: (value: string) => void;
}) {
  return (
    <div role="group" aria-label={label} className="flex flex-wrap gap-2">
      {options.map((option) => {
        const on = option.value === value;
        return (
          <button
            key={option.value}
            type="button"
            aria-pressed={on}
            onClick={() => onChange(on ? "" : option.value)}
            className={cn(
              "inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none",
              on ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised text-foreground hover:bg-pressed",
            )}
          >
            <ChipCheck selected={on} />
            {option.label}
          </button>
        );
      })}
    </div>
  );
}
