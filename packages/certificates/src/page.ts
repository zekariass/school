import type { CertificateOrientation, CertificatePageSize } from './types';
import { CERTIFICATE_ORIENTATIONS, CERTIFICATE_PAGE_SIZES } from './types';

export interface PageGeometry {
  pageSize: CertificatePageSize;
  orientation: CertificateOrientation;
  widthMm: number;
  heightMm: number;
  /** The value of CSS `@page { size: ... }`. */
  cssSize: string;
}

/** Long and short side in millimetres. */
const SIDES: Record<CertificatePageSize, [number, number]> = {
  A4: [297, 210],
  LETTER: [279.4, 215.9],
};

export function pageSizeOf(value: string): CertificatePageSize {
  return (CERTIFICATE_PAGE_SIZES as readonly string[]).includes(value) ? (value as CertificatePageSize) : 'A4';
}

export function orientationOf(value: string): CertificateOrientation {
  return (CERTIFICATE_ORIENTATIONS as readonly string[]).includes(value) ? (value as CertificateOrientation) : 'LANDSCAPE';
}

/** The page of a template; unknown values fall back to A4 landscape (the built-in default). */
export function pageGeometry(pageSize: string, orientation: string): PageGeometry {
  const size = pageSizeOf(pageSize);
  const turn = orientationOf(orientation);
  const [long, short] = SIDES[size];
  const landscape = turn === 'LANDSCAPE';
  return {
    pageSize: size,
    orientation: turn,
    widthMm: landscape ? long : short,
    heightMm: landscape ? short : long,
    cssSize: `${size === 'A4' ? 'A4' : 'letter'} ${landscape ? 'landscape' : 'portrait'}`,
  };
}
