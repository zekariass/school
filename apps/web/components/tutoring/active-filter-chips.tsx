"use client";

import { XIcon } from "lucide-react";
import { useTranslations } from "next-intl";

/** One filter of the search that was sent: its words and how to take it out. */
export interface FilterChip {
  key: string;
  label: string;
  onRemove: () => void;
}

/**
 * The removable chips above the results of the directory and of the group classes: the filters the last search was sent with.
 * Removing one asks the same counted search again, without that filter, by the person's own press. Nothing is drawn without
 * a chip. The decoration is `aria-hidden`; each remove button is 44 px wide and names its filter.
 */
export function ActiveFilterChips({ chips, testId }: { chips: readonly FilterChip[]; testId?: string }) {
  const t = useTranslations("tutoring.filterChips");
  if (chips.length === 0) return null;
  return (
    <ul className="flex flex-wrap gap-2" aria-label={t("active")} data-testid={testId}>
      {chips.map((chip) => (
        <li key={chip.key} className="inline-flex min-h-11 items-center gap-1 rounded-md border bg-card ps-4 pe-1 text-sm">
          {chip.label}
          <button
            type="button"
            className="grid size-11 place-items-center rounded-md hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
            aria-label={t("remove", { name: chip.label })}
            onClick={chip.onRemove}
          >
            <XIcon className="size-4" aria-hidden />
          </button>
        </li>
      ))}
    </ul>
  );
}
