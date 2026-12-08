"use client";

import { useQueries, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { DOCUMENTS_GC_MS, fetchCapabilities, fetchMyDocuments, fetchTemplates, rk } from "@/lib/reportcards/queries";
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
  /** Absent for the student's own documents. */
  studentId?: string;
}

/**
 * Whether the family navigation offers "Report cards": the API has no family capabilities, so it is the list of documents itself
 * that answers (200, empty or not). A school with the feature off answers 403 and offers nothing; while the answers are not in,
 * nothing is offered.
 */
export function useDocumentsAvailable(targets: readonly DocumentTarget[]): boolean {
  const results = useQueries({
    queries: targets.map(({ schoolId, studentId }) => ({
      queryKey: rk.mine(schoolId, studentId ?? "self"),
      queryFn: () => fetchMyDocuments(schoolId, studentId),
      gcTime: DOCUMENTS_GC_MS,
      staleTime: 5 * 60_000,
      retry: false,
    })),
  });
  return results.some((r) => r.isSuccess);
}
