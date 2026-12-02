"use client";

import { useQuery } from "@tanstack/react-query";
import { useSchool } from "@/components/school/school-context";
import { FEES_GC_MS, fetchItems, fetchPlans, fetchStructures, fk } from "@/lib/fees/queries";
import { fetchCampuses, fetchGrades, fetchYears, sk } from "@/lib/school/queries";

/** Pickers load one big page (the school's own set-up is small). */
const PICKER = 100;

export function useYears() {
  const { school } = useSchool();
  return useQuery({ queryKey: sk.years(school.id), queryFn: () => fetchYears(school.id), staleTime: 60_000 });
}

export function useGradeLevels() {
  const { school } = useSchool();
  return useQuery({ queryKey: sk.grades(school.id), queryFn: () => fetchGrades(school.id), staleTime: 60_000 });
}

/** Campuses are optional: when the call is refused or the school has none, the campus field is simply not offered. */
export function useCampuses() {
  const { school } = useSchool();
  return useQuery({ queryKey: sk.campuses(school.id), queryFn: () => fetchCampuses(school.id), staleTime: 300_000, retry: false });
}

/** The school's fee items for a picker (`activeOnly`) or to name the items of existing records. */
export function useItemOptions(activeOnly = true) {
  const { school } = useSchool();
  return useQuery({
    queryKey: fk.items(school.id, { picker: true, activeOnly }),
    queryFn: () => fetchItems(school.id, activeOnly ? { active: true } : {}, undefined, PICKER),
    staleTime: 30_000,
    gcTime: FEES_GC_MS,
  });
}

export function useStructureOptions(status?: "DRAFT" | "ACTIVE" | "ARCHIVED") {
  const { school } = useSchool();
  return useQuery({
    queryKey: fk.structures(school.id, { picker: true, status: status ?? "ANY" }),
    queryFn: () => fetchStructures(school.id, { ...(status ? { status } : {}) }, undefined, PICKER),
    staleTime: 30_000,
    gcTime: FEES_GC_MS,
  });
}

export function usePlanOptions() {
  const { school } = useSchool();
  return useQuery({
    queryKey: fk.plans(school.id, { picker: true }),
    queryFn: () => fetchPlans(school.id, { active: true }, undefined, PICKER),
    staleTime: 30_000,
    gcTime: FEES_GC_MS,
  });
}
