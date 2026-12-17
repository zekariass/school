"use client";

import { useState } from "react";
import { EMPTY_FILTERS, type FilterDraft } from "@/lib/tutor-directory/view";
import type { AreaStep } from "./area-picker";

/**
 * What is typed or chosen in the directory's filters, held by the page (not the form) so a removed chip can take its filter out
 * of the form too. Component memory only: nothing here goes to the address, storage or a title.
 */
export function useDirectoryFilters() {
  const [draft, setDraft] = useState<FilterDraft>(EMPTY_FILTERS);
  const [areaPath, setAreaPath] = useState<AreaStep[]>([]);
  // Remounts the area selects on a clear.
  const [round, setRound] = useState(0);
  return {
    draft,
    setDraft,
    areaPath,
    setAreaPath,
    round,
    clear: () => {
      setDraft(EMPTY_FILTERS);
      setAreaPath([]);
      setRound((n) => n + 1);
    },
  };
}

export type DirectoryFilters = ReturnType<typeof useDirectoryFilters>;
