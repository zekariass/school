import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';

import { REPORTCARDS_GC_MS, REPORTCARDS_ROOT, documentsKey, requestsKey } from './keys';
import { fetchDocuments, fetchRequests, requestTranscript } from './requests';
import { sharePdf } from './share';
import { deviceShareDeps } from './share-device';
import { isFeatureOff, isNothingHere } from './state';
import type { TranscriptPurpose } from './types';

/**
 * Everything here is memory-only: the keys sit under `reportcards`, which `isPersistableReportcardsQuery` keeps out of the
 * persisted cache, and a list nobody uses is dropped after three minutes. `networkMode: 'online'` pauses a read while the phone is
 * offline, so a screen opened without a connection has nothing to show and says that it needs one.
 */
const MEMORY = { gcTime: REPORTCARDS_GC_MS, networkMode: 'online' } as const;

const retry = (count: number, error: unknown) => !isFeatureOff(error) && !isNothingHere(error) && count < 2;

/** The issued documents of one child (a student: their own) in one school, in the API's order. */
export function useDocuments(schoolId: string, studentId: string | undefined) {
  return useQuery({
    queryKey: documentsKey(schoolId, studentId),
    queryFn: () => fetchDocuments(schoolId, studentId),
    staleTime: 30_000,
    retry,
    ...MEMORY,
  });
}

/** The family's transcript requests for one child, newest first (the API's order). */
export function useRequests(schoolId: string, studentId: string | undefined) {
  return useQuery({
    queryKey: requestsKey(schoolId, studentId),
    queryFn: () => fetchRequests(schoolId, studentId),
    staleTime: 30_000,
    retry,
    ...MEMORY,
  });
}

/**
 * Whether one of these schools offers report cards to this reader: the list of documents answered (an empty list counts). The
 * school has no separate capabilities answer for families, so a school that did not switch the feature on (403
 * `reportcards.feature_disabled`), a link without academics or a student who left (403 or 404) offers nothing, and nothing is
 * shown until the API answered. The list is the one the screen then opens, so it is read once.
 */
export function useDocumentsOffered(targets: readonly { schoolId: string; studentId: string | undefined }[]): boolean {
  const results = useQueries({
    queries: targets.map((target) => ({
      queryKey: documentsKey(target.schoolId, target.studentId),
      queryFn: () => fetchDocuments(target.schoolId, target.studentId),
      staleTime: 5 * 60_000,
      retry: false,
      ...MEMORY,
    })),
  });
  return results.some((result) => result.isSuccess);
}

/** Pull to refresh: everything of report cards starts again from the server. */
export function useRefreshReportcards(): () => Promise<void> {
  const client = useQueryClient();
  return () => client.invalidateQueries({ queryKey: [REPORTCARDS_ROOT] });
}

/**
 * Opens one document's PDF in the system's share sheet (save to Files, print, send). Nothing is kept: the mutation holds only the
 * ids it was started with (`gcTime: 0`), the link and the file live inside the call. `networkMode: 'always'` so that a phone
 * without a connection answers with an error at once instead of waiting.
 */
export function useSharePdf(dialogTitle: string) {
  return useMutation({
    gcTime: 0,
    networkMode: 'always',
    retry: false,
    mutationFn: ({ mediaId, serialNo }: { mediaId: string; serialNo: string | undefined }) => sharePdf(mediaId, serialNo, deviceShareDeps(dialogTitle)),
  });
}

/**
 * Asks for a transcript. The sheet makes one `Idempotency-Key` per user action and reuses it for a retry of the same request
 * (`gcTime: 0`: no variables stay behind).
 */
export function useRequestTranscript(schoolId: string, studentId: string | undefined) {
  const client = useQueryClient();
  return useMutation({
    gcTime: 0,
    networkMode: 'always',
    retry: false,
    mutationFn: ({ purpose, idempotencyKey }: { purpose: TranscriptPurpose; idempotencyKey: string }) =>
      requestTranscript(schoolId, { purpose, studentId }, { idempotencyKey }),
    onSuccess: () => client.invalidateQueries({ queryKey: requestsKey(schoolId, studentId) }),
  });
}
