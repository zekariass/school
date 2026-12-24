"use client";

import { useQuery } from "@tanstack/react-query";
import { useSchool } from "@/components/school/school-context";
import { ck, CERT_GC_MS, fetchArt, fetchTemplates } from "@/lib/certificates/queries";

/** The school's certificate templates (inactive ones too). The API answers 403 `certificate.feature_disabled` when the feature is off. */
export function useTemplates() {
  const { school } = useSchool();
  return useQuery({ queryKey: ck.templates(school.id), queryFn: () => fetchTemplates(school.id), gcTime: CERT_GC_MS, staleTime: 30_000 });
}

/** The school's art library (inactive art too). */
export function useArt(enabled = true) {
  const { school } = useSchool();
  return useQuery({ queryKey: ck.art(school.id), queryFn: () => fetchArt(school.id), gcTime: CERT_GC_MS, staleTime: 30_000, enabled });
}
