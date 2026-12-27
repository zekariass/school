import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';

import { useDataSaver } from '@/lib/data-saver/use-data-saver';

import { CERTIFICATES_GC_MS, badgesKey, certificateKey, classAccessKey, sheetKey } from './keys';
import { buildPrintJob } from './job';
import { fetchBadges, fetchCanPrintCertificates, fetchCertificate, fetchSheet } from './requests';
import { devicePictureDeps, devicePrintDeps } from './print-device';
import { printCertificates, sharePdf } from './share';
import { isFeatureOff, isNotFound } from './state';
import type { CertificateView } from './types';

/**
 * Everything here is memory-only: the keys sit under `certificates`, which `isPersistableCertificateQuery` keeps out of the
 * persisted cache, and an unused answer is dropped after three minutes. `networkMode: 'online'` pauses a read while the phone is
 * offline, so a screen opened without a connection has nothing to show and says that it needs one.
 */
const MEMORY = { gcTime: CERTIFICATES_GC_MS, networkMode: 'online' } as const;

const retry = (count: number, error: unknown) => !isFeatureOff(error) && !isNotFound(error) && count < 2;

/** One student's certificate for one badge. `language` null: the API's own choice among the school's languages. */
export function useCertificate(schoolId: string, studentId: string, badgeId: string, language: string | null) {
  return useQuery({
    queryKey: certificateKey(schoolId, studentId, badgeId, language),
    queryFn: () => fetchCertificate(schoolId, studentId, badgeId, language),
    staleTime: 30_000,
    placeholderData: keepPreviousData,
    retry,
    ...MEMORY,
  });
}

/** A class's certificates for one badge: its active holders, by name (at most 200). Read only when the screen asks. */
export function useSheet(schoolId: string, classId: string, badgeId: string | null, language: string | null) {
  return useQuery({
    queryKey: sheetKey(schoolId, classId, badgeId ?? 'none', language),
    queryFn: () => fetchSheet(schoolId, classId, badgeId!, language),
    enabled: badgeId !== null,
    staleTime: 30_000,
    placeholderData: keepPreviousData,
    retry,
    ...MEMORY,
  });
}

/** The school's badges, for the teacher's choice. */
export function useBadges(schoolId: string) {
  return useQuery({
    queryKey: badgesKey(schoolId),
    queryFn: () => fetchBadges(schoolId),
    staleTime: 60_000,
    retry,
    ...MEMORY,
  });
}

/**
 * Whether the entry point of a class is offered: the API's `canPrintCertificates`. Nothing shows while it loads or when it fails
 * (offline, a school without the feature): the flag is never guessed.
 */
export function useCanPrintCertificates(schoolId: string | undefined, classId: string | undefined): boolean {
  const query = useQuery({
    queryKey: classAccessKey(schoolId ?? '', classId ?? ''),
    queryFn: () => fetchCanPrintCertificates(schoolId!, classId!),
    enabled: !!schoolId && !!classId,
    staleTime: 60_000,
    retry: false,
    ...MEMORY,
  });
  return query.data === true;
}

export type PrintAction = 'print' | 'share';

/**
 * Print or "save or share as PDF" for the given certificates. A mutation with `gcTime: 0`: the document (names and pictures)
 * lives inside this one call and is gone when it ends. `dialogTitle` is the share sheet's own title, from the catalog.
 */
export function usePrintCertificates(dialogTitle: string) {
  const dataSaver = useDataSaver();
  return useMutation({
    gcTime: 0,
    mutationFn: async ({ action, views }: { action: PrintAction; views: readonly CertificateView[] }) => {
      const job = await buildPrintJob(views, devicePictureDeps, { dataSaver });
      if (!job) return 'empty' as const;
      const deps = devicePrintDeps(dialogTitle);
      return action === 'print' ? printCertificates(job, deps) : sharePdf(job, deps);
    },
  });
}
