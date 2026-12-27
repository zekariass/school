import type { CertificateColors } from './colors';
import { certificateColors, paletteOf } from './colors';
import type { SvgNode } from './designs';
import { decoration, designOf, MODERN_BAND_MM } from './designs';
import type { PageGeometry } from './page';
import { pageGeometry } from './page';
import type { CertificateDefaults, CertificateDesign, CertificateInput, CertificatePalette } from './types';

export interface CertificateSignatureModel {
  name: string;
  title: string | null;
}

/** Everything a client needs to draw one certificate, already decided. Media are ids: each client turns them into links. */
export interface CertificateModel {
  design: CertificateDesign;
  palette: CertificatePalette;
  page: PageGeometry;
  colors: CertificateColors;
  language: string;
  dir: 'ltr' | 'rtl';
  headline: string;
  presented: string;
  studentName: string;
  /** Font size of the name in millimetres: long names shrink so that the name stays on one line. */
  nameSizeMm: number;
  earned: string;
  badgeName: string;
  description: string | null;
  closing: string | null;
  /** The date line, already formatted by the client in the school's zone and calendar, or null when not shown. */
  dateLine: string | null;
  schoolName: string | null;
  showBadgeIcon: boolean;
  media: {
    logo: string | null;
    background: string | null;
    emblem: string | null;
    /** One entry per signature block, in order. */
    signatures: (string | null)[];
  };
  signatures: CertificateSignatureModel[];
  decoration: SvgNode | null;
}

/** Trimmed, inner runs of white space collapsed; null when nothing is left. */
export function cleanText(value: string | null | undefined): string | null {
  if (value == null) return null;
  const text = value.replace(/\s+/g, ' ').trim();
  return text.length > 0 ? text : null;
}

/** Languages written right to left (by primary subtag). The certificate's direction follows its language. */
const RIGHT_TO_LEFT = new Set(['ar', 'dv', 'fa', 'he', 'ku', 'ps', 'sd', 'ug', 'ur', 'yi']);

export function directionOf(language: string): 'ltr' | 'rtl' {
  return RIGHT_TO_LEFT.has(language.split('-')[0]?.toLowerCase() ?? '') ? 'rtl' : 'ltr';
}

/** The content area's width in millimetres (the stylesheet's insets). */
export function contentWidthMm(design: CertificateDesign, page: PageGeometry): number {
  const sides = page.orientation === 'LANDSCAPE' ? 48 : 40;
  return page.widthMm - sides - (design === 'MODERN' ? MODERN_BAND_MM - 6 : 0);
}

/**
 * The name's font size: the largest that fits the content width on one line, at most 16 mm (landscape) or 13 mm (portrait)
 * and at least 6 mm. Characters are counted as code points and estimated at 0.56 em, a safe average for the serif faces
 * used; the stylesheet still ellipsizes as a last resort.
 */
export function nameSizeMm(name: string, design: CertificateDesign, page: PageGeometry): number {
  const largest = page.orientation === 'LANDSCAPE' ? 16 : 13;
  const length = Math.max(1, [...name].length);
  const fit = (contentWidthMm(design, page) - 8) / (length * 0.56);
  return Math.round(Math.max(6, Math.min(largest, fit)) * 10) / 10;
}

export interface BuildOptions {
  defaults: CertificateDefaults;
  /** The formatted award line ("Awarded on 12 December 2026"), made by the client in the school's zone and calendar. */
  dateLine?: string | null;
}

/** Decides what a certificate shows (docs/Certificate_Rules.md C6). Pure: the same input draws the same page everywhere. */
export function buildCertificate(input: CertificateInput, options: BuildOptions): CertificateModel {
  const t = input.template;
  const design = designOf(t.design);
  const palette = paletteOf(t.palette);
  const page = pageGeometry(t.pageSize, t.orientation);
  const colors = certificateColors(palette);
  const studentName = cleanText(input.studentName) ?? '';
  const signatures = t.signatures.slice(0, 2).map((s) => ({ name: cleanText(s.name) ?? '', title: cleanText(s.title) }));
  return {
    design,
    palette,
    page,
    colors,
    language: input.language,
    dir: directionOf(input.language),
    headline: cleanText(t.texts.headline) ?? options.defaults.headline,
    presented: cleanText(t.texts.presented) ?? options.defaults.presented,
    studentName,
    nameSizeMm: nameSizeMm(studentName, design, page),
    earned: options.defaults.earned,
    badgeName: cleanText(input.badge.name) ?? '',
    description: t.options.showBadgeDescription ? cleanText(input.badge.description) : null,
    closing: cleanText(t.texts.closing),
    dateLine: t.options.showDate ? cleanText(options.dateLine) : null,
    schoolName: t.options.showSchoolName ? cleanText(input.school.name) : null,
    showBadgeIcon: t.options.showBadgeIcon,
    media: {
      logo: t.options.showLogo ? (input.school.logoMediaId ?? null) : null,
      background: t.backgroundMediaId ?? null,
      emblem: t.emblemMediaId ?? null,
      signatures: t.signatures.slice(0, 2).map((s) => s.artMediaId ?? null),
    },
    signatures,
    decoration: decoration(design, colors, page),
  };
}

/**
 * Where the signature blocks go in the footer's three columns (left, centre is the seal, right): one block goes to the right,
 * two go left and right.
 */
export function signatureSlots(model: CertificateModel): [number | null, number | null] {
  if (model.signatures.length === 0) return [null, null];
  if (model.signatures.length === 1) return [null, 0];
  return [0, 1];
}

/** The CSS custom properties of one certificate (set on its root element). */
export function certificateStyleVars(model: CertificateModel): Record<string, string> {
  const c = model.colors;
  return {
    '--cert-w': `${model.page.widthMm}mm`,
    '--cert-h': `${model.page.heightMm}mm`,
    '--cert-name': `${model.nameSizeMm}mm`,
    '--cert-paper': c.paper,
    '--cert-ink': c.ink,
    '--cert-muted': c.muted,
    '--cert-accent': c.accent,
    '--cert-accent-text': c.accentText,
    '--cert-soft': c.soft,
    '--cert-gold': c.gold,
  };
}
