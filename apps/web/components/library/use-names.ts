"use client";

import { useLocale } from "next-intl";
import { useMemo } from "react";
import { categoryLabel } from "@/lib/library/view";
import type { NameLookup } from "./resource-card";
import { useCategories, useGrades, useSubjects } from "./use-library";

/** Names of grade levels, subjects and categories by id, for the lists. An unknown id shows nothing. */
export function useNameLookup(schoolId: string): NameLookup {
  const locale = useLocale();
  const grades = useGrades(schoolId).data;
  const subjects = useSubjects(schoolId).data;
  const categories = useCategories(schoolId).data;
  return useMemo(
    () => ({
      grade: (id) => grades?.find((g) => g.id === id)?.name ?? "",
      subject: (id) => subjects?.find((s) => s.id === id)?.name ?? "",
      category: (id) => categoryLabel(categories, id, locale),
    }),
    [grades, subjects, categories, locale],
  );
}
