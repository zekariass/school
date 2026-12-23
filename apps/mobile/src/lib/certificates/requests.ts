import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import type { PrintVariant } from './images';
import type { BadgeView, CertificateView, ClassCertificates } from './types';

/**
 * One call per endpoint of the certificates, typed from the generated client. The API authorizes every read (who may print, the
 * feature switch, the family setting); nothing is decided here. `language` is sent only when the person picked one.
 */

const withLanguage = (language: string | null) => (language ? { language } : {});

export const fetchCertificate = (schoolId: string, studentId: string, badgeId: string, language: string | null): Promise<CertificateView> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/students/{studentId}/badges/{badgeId}/certificate', {
        params: { path: { schoolId, studentId, badgeId }, query: withLanguage(language) },
      }),
    ),
  );

/** The class sheet: at most 200 holders (`truncated` says more exist). The API audits every read of it. */
export const fetchSheet = (schoolId: string, classId: string, badgeId: string, language: string | null): Promise<ClassCertificates> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/schools/{schoolId}/classes/{classId}/badges/{badgeId}/certificates', {
        params: { path: { schoolId, classId, badgeId }, query: withLanguage(language) },
      }),
    ),
  );

/** The school's active badges, in the caller's language (school members only). */
export const fetchBadges = (schoolId: string): Promise<BadgeView[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/badges', { params: { path: { schoolId } } })));

/** The class overview's flag: the feature and badges are on and the caller teaches the class. */
export const fetchCanPrintCertificates = (schoolId: string, classId: string): Promise<boolean> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/classes/{classId}/points', { params: { path: { schoolId, classId } } })).canPrintCertificates);

/** A signed link (five minutes) to one rendition of a picture of the certificate; used for one download and kept nowhere. */
export const fetchPictureLink = (mediaId: string, variant: PrintVariant): Promise<string> =>
  request(async () => unwrap(await api.GET('/api/v1/media/{id}/url', { params: { path: { id: mediaId }, query: { variant } } })).url);
