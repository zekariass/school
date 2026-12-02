"use client";

import { useQuery } from "@tanstack/react-query";
import { FEES_GC_MS, fetchFamilyInvoices, fk } from "@/lib/fees/queries";

/**
 * Whether the guardian has any invoice to look at, so that the "Fees" pill appears only for families whose school uses fees
 * (the API answers an empty list while the feature is off or the link carries no fee access). One read of a page of one.
 */
export function useFamilyHasFees(): boolean {
  const query = useQuery({
    queryKey: fk.familyAny,
    queryFn: async () => (await fetchFamilyInvoices(undefined, undefined, 1)).items.length > 0,
    staleTime: 5 * 60_000,
    gcTime: FEES_GC_MS,
    retry: false,
  });
  return query.data === true;
}
