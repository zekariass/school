import type { CertificateView } from './types';

/** A certificate as the API sends it (test data only; every value is made up). */
export function certificateFixture(overrides: Partial<CertificateView> = {}, template: Partial<CertificateView['template']> = {}): CertificateView {
  return {
    studentId: '11111111-1111-4111-8111-111111111111',
    studentName: 'Sample Student',
    awardedAt: '2026-12-22T21:30:00Z',
    badge: { id: '22222222-2222-4222-8222-222222222222', name: 'Star Reader', description: 'Read ten books', names: { en: 'Star Reader' }, descriptions: { en: 'Read ten books' } },
    language: 'en',
    languages: ['en', 'am'],
    school: { id: '33333333-3333-4333-8333-333333333333', name: 'Sample School', timeZone: 'Africa/Addis_Ababa', calendarCode: 'GREGORIAN' },
    template: {
      design: 'CLASSIC',
      palette: 'GRAPE',
      pageSize: 'A4',
      orientation: 'LANDSCAPE',
      texts: {},
      options: { showLogo: true, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: false, showDate: true },
      signatures: [],
      ...template,
    },
    ...overrides,
  };
}

export const LOGO_ID = '44444444-4444-4444-8444-444444444444';
export const BACKGROUND_ID = '55555555-5555-4555-8555-555555555555';
export const EMBLEM_ID = '66666666-6666-4666-8666-666666666666';
export const SIGNATURE_ID = '77777777-7777-4777-8777-777777777777';

/** JPEG magic bytes followed by a few bytes: enough for the sniffing, not a real picture. */
export const JPEG_BYTES = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3]);
