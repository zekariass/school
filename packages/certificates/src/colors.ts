import { palette } from '@school/design-tokens';
import type { CertificatePalette } from './types';
import { CERTIFICATE_PALETTES } from './types';

/**
 * The colours of one certificate. A certificate is paper: it is always drawn light, whatever the app's theme, so these are
 * fixed shades of the token palette and never the theme's semantic colours (which turn dark in dark mode).
 */
export interface CertificateColors {
  paper: string;
  /** Body text. */
  ink: string;
  /** Secondary text (the "presented" line, titles, the date). */
  muted: string;
  /** Lines and shapes of the decoration. */
  accent: string;
  /** Text in the accent colour (headline, badge name): one step darker, for contrast on white. */
  accentText: string;
  /** Wide soft shapes. */
  soft: string;
  /** Washes. */
  faint: string;
  /** The second colour of the decoration (stars, seals, the line under the name). */
  gold: string;
}

const SCALES = {
  GRAPE: palette.grape,
  SKY: palette.sky,
  MEADOW: palette.meadow,
  SUNSHINE: palette.sunshine,
  CORAL: palette.coral,
  SLATE: palette.slate,
} as const;

export function paletteOf(value: string): CertificatePalette {
  return (CERTIFICATE_PALETTES as readonly string[]).includes(value) ? (value as CertificatePalette) : 'GRAPE';
}

export function certificateColors(value: string): CertificateColors {
  const name = paletteOf(value);
  const scale = SCALES[name];
  return {
    paper: palette.white,
    ink: palette.slate[900],
    muted: palette.slate[600],
    accent: scale[600],
    // SUNSHINE's 700 is still below 4.5:1 on white for small text; its 800 is not.
    accentText: name === 'SUNSHINE' ? scale[800] : scale[700],
    soft: scale[200],
    faint: scale[50],
    gold: name === 'SUNSHINE' ? palette.coral[400] : palette.sunshine[400],
  };
}
