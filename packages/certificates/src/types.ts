/** The built-in designs (docs/Certificate_Rules.md C4). PLAIN draws nothing: it is meant for the school's own background art. */
export const CERTIFICATE_DESIGNS = ['CLASSIC', 'RIBBON', 'STARS', 'MODERN', 'PLAIN'] as const;
export type CertificateDesign = (typeof CERTIFICATE_DESIGNS)[number];

/** Palettes of the design tokens; no free colours. */
export const CERTIFICATE_PALETTES = ['GRAPE', 'SKY', 'MEADOW', 'SUNSHINE', 'CORAL', 'SLATE'] as const;
export type CertificatePalette = (typeof CERTIFICATE_PALETTES)[number];

export const CERTIFICATE_PAGE_SIZES = ['A4', 'LETTER'] as const;
export type CertificatePageSize = (typeof CERTIFICATE_PAGE_SIZES)[number];

export const CERTIFICATE_ORIENTATIONS = ['LANDSCAPE', 'PORTRAIT'] as const;
export type CertificateOrientation = (typeof CERTIFICATE_ORIENTATIONS)[number];

export interface CertificateOptionsInput {
  showLogo: boolean;
  showSchoolName: boolean;
  showBadgeIcon: boolean;
  showBadgeDescription: boolean;
  showDate: boolean;
}

/**
 * The part of the API's `CertificateView` that the drawing needs. Structural on purpose, so that this package does not depend
 * on the generated client and the editor's preview can pass sample data.
 */
export interface CertificateInput {
  studentName: string;
  badge: { name: string; description?: string | null };
  school: { name: string; logoMediaId?: string | null };
  language: string;
  template: {
    design: string;
    palette: string;
    pageSize: string;
    orientation: string;
    texts: { headline?: string | null; presented?: string | null; closing?: string | null };
    options: CertificateOptionsInput;
    backgroundMediaId?: string | null;
    emblemMediaId?: string | null;
    signatures: ReadonlyArray<{ name: string; title?: string | null; artMediaId?: string | null }>;
  };
}

/** The catalog's sentences in the certificate's language, used where the school wrote no text. */
export interface CertificateDefaults {
  headline: string;
  presented: string;
  /** The line above the badge's name ("for earning the badge"). */
  earned: string;
}
