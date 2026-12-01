import { useQuery } from '@tanstack/react-query';

import { ApiRequestError } from '@/lib/api-error';
import { scaledInterval } from '@/lib/data-saver/rules';
import { getDataSaver } from '@/lib/data-saver/state';

import { ATTENDANCE_QR_GC_MS, methodsKey, sessionKey } from './keys';
import { NO_QR_METHODS, UNKNOWN_QR_METHODS, qrMethodsOf, type QrMethods } from './methods';
import { fetchMethods, fetchSession } from './requests';
import { LIVE_LIST_POLL_MS } from './session-model';

/**
 * Everything here is memory-only: the keys sit under `attendance-qr` (`isPersistableAttendanceQrQuery`), and an unused answer
 * is dropped after three minutes. Rotating codes and card tokens are never queries (see `keys.ts`).
 */

/**
 * The QR methods a school has on. An answer the API refused (attendance off, no access) means nothing is on; no answer yet
 * (loading, offline) is "not known", which keeps only the offline-capable entry point (the card scanner) visible.
 */
export function useQrMethods(schoolId: string | undefined): QrMethods {
  const query = useQuery({
    queryKey: methodsKey(schoolId ?? ''),
    enabled: !!schoolId,
    gcTime: ATTENDANCE_QR_GC_MS,
    staleTime: 5 * 60_000,
    queryFn: () => fetchMethods(schoolId!),
  });
  if (query.data) return qrMethodsOf(query.data);
  if (query.error instanceof ApiRequestError && query.error.status !== undefined) return NO_QR_METHODS;
  return UNKNOWN_QR_METHODS;
}

/** A session and its live list, asked again every few seconds while `active` (the screen is in front). */
export function useQrSession(schoolId: string | undefined, sessionId: string | undefined, active: boolean) {
  return useQuery({
    queryKey: sessionKey(schoolId ?? '', sessionId ?? ''),
    enabled: !!schoolId && !!sessionId,
    gcTime: ATTENDANCE_QR_GC_MS,
    staleTime: 0,
    refetchInterval: () => scaledInterval(active ? LIVE_LIST_POLL_MS : false, getDataSaver()),
    // A list that cannot be fetched (offline) is a gap, not a failure: the code keeps showing, the list catches up later.
    retry: false,
    networkMode: 'online',
    queryFn: () => fetchSession(schoolId!, sessionId!),
  });
}
