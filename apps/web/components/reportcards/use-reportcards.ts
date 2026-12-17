"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { DOCUMENTS_GC_MS, fetchCapabilities, fetchFamilyCapabilities, fetchTemplates, rk } from "@/lib/reportcards/queries";
import { createKeyTracker } from "@/lib/reportcards/view";

const base = { gcTime: DOCUMENTS_GC_MS, retry: false, staleTime: 20_000 } as const;

export function useDocumentCapabilities(schoolId: string) {
  return useQuery({ queryKey: rk.capabilities(schoolId), queryFn: () => fetchCapabilities(schoolId), ...base, staleTime: 60_000 });
}

export function useTemplates(schoolId: string) {
  return useQuery({ queryKey: rk.templates(schoolId), queryFn: () => fetchTemplates(schoolId), ...base, staleTime: 5 * 60_000 });
}

/** A `createKeyTracker` that lives as long as one form. */
export function useKeyTracker() {
  return useState(() => createKeyTracker())[0];
}

export interface DocumentTarget {
  schoolId: string;
  studentId: string;
}

/**
 * Whether the navigation offers "Report cards": the API's capabilities name one of these students at one of these schools (only
 * schools with the feature on are named). Nothing is offered while the answer is not in.
 */
export function useDocumentsAvailable(targets: readonly DocumentTarget[]): boolean {
  const capabilities = useQuery({
    queryKey: rk.familyCapabilities,
    queryFn: fetchFamilyCapabilities,
    enabled: targets.length > 0,
    gcTime: DOCUMENTS_GC_MS,
    staleTime: 5 * 60_000,
    retry: false,
  });
  return (capabilities.data?.students ?? []).some((e) => targets.some((t) => t.schoolId === e.schoolId && t.studentId === e.studentId));
}
