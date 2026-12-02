"use client";

import { useQuery } from "@tanstack/react-query";
import { useSchool } from "@/components/school/school-context";
import { SP } from "@/lib/school/access";
import { fetchTemplates, ik, IDCARDS_GC_MS } from "@/lib/idcards/queries";

/**
 * Whether the school has ID cards and student numbers switched on, for the menu and the pages: the template list answers 200
 * for a card manager of a school with the feature, 403 `idcard.feature_disabled` otherwise. Only asked of card managers;
 * any failure is "not available" (the API decides on every call).
 */
export function useIdCardsAvailable(options: { enabled?: boolean } = {}) {
  const { school, permissions } = useSchool();
  return useQuery({
    queryKey: ik.availability(school.id),
    queryFn: async () => {
      try {
        await fetchTemplates(school.id);
        return true;
      } catch {
        return false;
      }
    },
    enabled: (options.enabled ?? true) && permissions.has(SP.idcardsManage),
    staleTime: 5 * 60_000,
    gcTime: IDCARDS_GC_MS,
    retry: false,
  });
}

/** The school's card templates (the print page and the batch need them). Memory only, short `gcTime`. */
export function useTemplates(options: { enabled?: boolean } = {}) {
  const { school } = useSchool();
  return useQuery({
    queryKey: ik.templates(school.id),
    queryFn: () => fetchTemplates(school.id),
    enabled: options.enabled ?? true,
    gcTime: IDCARDS_GC_MS,
    retry: false,
  });
}
