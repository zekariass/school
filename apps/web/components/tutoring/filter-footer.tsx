"use client";

import { SearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";

/**
 * The foot of a filters rail: "Search" (with the number of filters set) and "Clear filters", always in reach: the footer sticks to
 * the bottom of the screen while the long rail is on screen, on a desktop and in the folded panel of a phone. The form it sits
 * in has `p-4`, which the negative margins cancel so the bar spans the card. Search is the form's submit button; nothing
 * is sent on a change of a field.
 */
export function FilterFooter({ active, onReset }: { active: number; onReset: () => void }) {
  const tf = useTranslations("tutorDirectory.filters");
  return (
    <div className="sticky bottom-0 z-10 -mx-4 -mb-4 flex gap-2 rounded-b-2xl border-t bg-card px-4 py-3" data-testid="filter-footer">
      <Button type="submit" className="min-h-11 flex-1">
        <SearchIcon className="size-4" aria-hidden />
        {active > 0 ? tf("searchCount", { count: active }) : tf("search")}
      </Button>
      <Button type="button" variant="outline" className="min-h-11" onClick={onReset}>
        {tf("reset")}
      </Button>
    </div>
  );
}
