import { Noto_Serif, Noto_Serif_Ethiopic } from "next/font/google";

/**
 * The certificate's display and body faces, self-hosted by next/font like the app's own fonts (no request to a font service
 * from the browser) and loaded only where a certificate is drawn. Noto Serif covers Latin text, Noto Serif Ethiopic Ge'ez
 * script; any other script falls back to the system serif of the shared stylesheet.
 */
const latin = Noto_Serif({ subsets: ["latin", "latin-ext"], weight: ["400", "700"], style: ["normal", "italic"], display: "swap", preload: false });
const ethiopic = Noto_Serif_Ethiopic({ subsets: ["ethiopic"], weight: ["400", "700"], display: "swap", preload: false });

/** The font stack the certificate uses for its display and body text (sets `--cert-display` and `--cert-body`). */
export const CERTIFICATE_FONT_STACK = `${latin.style.fontFamily}, ${ethiopic.style.fontFamily}, ui-serif, Georgia, serif`;

export const CERTIFICATE_FONT_CSS = `.cert{--cert-display:${CERTIFICATE_FONT_STACK};--cert-body:${CERTIFICATE_FONT_STACK}}`;

/** Resolves when both faces are loaded (or could not be): printing waits for it so that the paper never shows a fallback face. */
export function loadCertificateFonts(): Promise<void> {
  const fonts = typeof document === "undefined" ? undefined : document.fonts;
  if (!fonts) return Promise.resolve();
  const families = [latin.style.fontFamily, ethiopic.style.fontFamily];
  const loads = families.flatMap((family) => [`400 16px ${family}`, `700 16px ${family}`]).map((font, i) => fonts.load(font, i < 2 ? "Aa" : "ሀ"));
  return Promise.allSettled(loads).then(() => undefined);
}
