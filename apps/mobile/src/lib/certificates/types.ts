import type { components } from '@school/api-client';

type S = components['schemas'];

/** One certificate as the API sends it: everything the printed page shows (docs/Certificate_Rules.md C6). */
export type CertificateView = S['CertificateView'];
export type ClassCertificates = S['ClassCertificates'];
export type BadgeView = S['BadgeView'];
