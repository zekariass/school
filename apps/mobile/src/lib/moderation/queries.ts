import { onlineManager, useQuery } from '@tanstack/react-query';
import { useSyncExternalStore } from 'react';

import { safetyLine, type SafetyLine } from '@school/validation/safety';

import { useMe } from '@/lib/auth/use-me';
import { countriesQuery } from '@/lib/country/queries';

import { emergencyCountry, emergencyText } from './emergency';
import { MODERATION_GC_MS, emergencyInfoKey } from './keys';
import { fetchEmergencyInfo } from './requests';

/**
 * The safety text for the person and (when known) the school of what they are reporting, as the API wrote it. Asked for only while
 * a report sheet is open (`enabled`); memory only (`moderation` root), dropped after five minutes and at sign-out. `null` while it
 * loads, when the country has no text, and when the request fails: the sheet then simply shows no safety line.
 */
export function useSafetyText(schoolId: string | null | undefined, enabled: boolean): string | null {
  const me = useMe();
  const country = emergencyCountry(me.data, schoolId);
  const query = useQuery({
    queryKey: emergencyInfoKey(country ?? 'none'),
    queryFn: () => fetchEmergencyInfo(country!),
    enabled: enabled && !!country,
    staleTime: MODERATION_GC_MS,
    gcTime: MODERATION_GC_MS,
    retry: false,
  });
  return emergencyText(query.data);
}

/**
 * The line of the sign-in screens: the platform default country's safety text (`GET /safety/emergency-info` is public: nothing about
 * the person is sent and no session is needed), else the generic translated sentence. Memory only (`moderation` root).
 */
export function useSignInSafetyLine(): SafetyLine {
  const meta = useQuery(countriesQuery);
  const country = meta.data?.defaultCountry;
  const info = useQuery({
    queryKey: emergencyInfoKey(country ?? 'none'),
    queryFn: () => fetchEmergencyInfo(country!),
    enabled: !!country,
    staleTime: MODERATION_GC_MS,
    gcTime: MODERATION_GC_MS,
    retry: false,
  });
  return safetyLine({ countryPending: meta.isPending, country, infoPending: info.isPending && !!country, text: emergencyText(info.data) });
}

/** Whether the phone has a connection (a report is never queued: it needs one). */
export function useIsOnline(): boolean {
  return useSyncExternalStore(
    (listener) => onlineManager.subscribe(listener),
    () => onlineManager.isOnline(),
    () => true,
  );
}
