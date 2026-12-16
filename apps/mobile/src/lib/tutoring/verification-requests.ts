import { useQuery } from '@tanstack/react-query';

import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { TUTORING_GC_MS, ownVerificationKey } from './keys';

/**
 * The tutor's own verification (U-62): the requirements of the country with the tutor's document for each, its state and, for a
 * document with a validity period, the day it stops counting. A document is a photo uploaded to the tutor's own account
 * (`VERIFICATION_DOC`) and attached here; the phone never shows it back (only a reviewer opens one). Memory only, like the rest of the
 * tutor's own side: nothing here is kept on the phone.
 */
export const fetchVerification = () => request(async () => unwrap(await api.GET('/api/v1/tutors/me/verification')));

export const attachDocument = (requirementCode: string, mediaId: string) =>
  request(async () => unwrap(await api.PUT('/api/v1/tutors/me/verification/documents/{requirementCode}', { params: { path: { requirementCode } }, body: { mediaId } })));

export const submitVerification = () => request(async () => unwrap(await api.POST('/api/v1/tutors/me/verification/submit')));

export const useOwnVerification = () =>
  useQuery({ queryKey: ownVerificationKey, queryFn: fetchVerification, gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false, staleTime: 30_000 });
