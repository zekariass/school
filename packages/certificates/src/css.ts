import type { PageGeometry } from './page';

const SERIF = 'ui-serif, Georgia, "Times New Roman", "Noto Serif Ethiopic", "Kefa", "Noto Sans Ethiopic", serif';
const SANS = 'system-ui, -apple-system, "Segoe UI", Roboto, "Noto Sans Ethiopic", "Kefa", sans-serif';

/**
 * The one stylesheet of a certificate, used by the web page and the phone's printed document alike. Sizes are millimetres
 * of paper; colours come from the custom properties of `certificateStyleVars`. A client may set `--cert-display` and
 * `--cert-body` to its own loaded fonts. Art of kind EMBLEM and SIGNATURE is multiplied onto the paper (images are stored
 * flattened onto white, so the white around a seal or an ink signature disappears).
 */
export const CERTIFICATE_CSS = `
.cert{position:relative;box-sizing:border-box;width:var(--cert-w);height:var(--cert-h);overflow:hidden;background:var(--cert-paper);color:var(--cert-ink);font-family:var(--cert-body,${SERIF});-webkit-print-color-adjust:exact;print-color-adjust:exact;break-inside:avoid;page-break-inside:avoid}
.cert *{box-sizing:border-box}
.cert__background{position:absolute;inset:0;width:100%;height:100%;object-fit:cover;display:block}
.cert__decoration{position:absolute;inset:0;pointer-events:none}
.cert__decoration svg{display:block;width:100%;height:100%}
.cert__content{position:absolute;top:18mm;bottom:15mm;left:24mm;right:24mm;display:flex;flex-direction:column;align-items:center;justify-content:space-between;gap:3mm;text-align:center}
.cert[data-orientation="PORTRAIT"] .cert__content{top:26mm;bottom:22mm;left:20mm;right:20mm;justify-content:space-around}
.cert[data-orientation="PORTRAIT"] .cert__headline{font-size:10.5mm}
.cert[data-design="MODERN"] .cert__content{left:48mm;right:20mm}
.cert[data-design="MODERN"][data-orientation="PORTRAIT"] .cert__content{left:44mm;right:16mm}
.cert__header{display:flex;flex-direction:column;align-items:center;gap:1.5mm}
.cert__logo{display:block;height:16mm;max-width:50mm;object-fit:contain}
.cert__school{margin:0;font-family:var(--cert-sans,${SANS});font-size:3.8mm;font-weight:600;letter-spacing:.12em;text-transform:uppercase;color:var(--cert-muted)}
.cert__main{display:flex;flex-direction:column;align-items:center;gap:2.8mm;max-width:100%}
.cert[data-background] .cert__main{background:rgba(255,255,255,.82);border-radius:3mm;padding:3mm 7mm}
.cert__headline{margin:0;font-family:var(--cert-display,${SERIF});font-size:12.5mm;line-height:1.12;font-weight:700;letter-spacing:.02em;color:var(--cert-accent-text)}
.cert__presented{margin:0;font-size:4.8mm;font-style:italic;color:var(--cert-muted)}
.cert__name{margin:1mm 0 0;max-width:100%;padding:0 4mm 1.5mm;border-bottom:.5mm solid var(--cert-gold);font-family:var(--cert-display,${SERIF});font-size:var(--cert-name);line-height:1.18;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.cert__earned{margin:1.5mm 0 0;font-size:4.4mm;color:var(--cert-muted)}
.cert__badge{margin:0;display:inline-flex;align-items:center;gap:2mm;font-family:var(--cert-display,${SERIF});font-size:7.5mm;line-height:1.2;font-weight:700;color:var(--cert-accent-text)}
.cert__medal{display:inline-block;flex:none;width:10mm;height:10mm}
.cert__medal svg{display:block;width:100%;height:100%}
.cert__description{margin:0;max-width:180mm;font-size:4mm;line-height:1.35;color:var(--cert-muted)}
.cert__closing{margin:0;max-width:190mm;font-size:4.2mm;line-height:1.4}
.cert__footer{width:100%;display:grid;grid-template-columns:1fr auto 1fr;align-items:end;gap:8mm}
.cert__signature{display:flex;flex-direction:column;align-items:center;min-width:0}
.cert__signature-art{display:block;height:14mm;max-width:55mm;object-fit:contain;mix-blend-mode:multiply;margin-bottom:-1.5mm}
.cert__signature-name{margin:0;width:100%;max-width:70mm;border-top:.3mm solid var(--cert-ink);padding-top:1.5mm;font-size:3.9mm;font-weight:700}
.cert__signature-title{margin:0;font-size:3.4mm;color:var(--cert-muted)}
.cert__seal{display:flex;flex-direction:column;align-items:center;gap:1.5mm}
.cert__emblem{display:block;height:24mm;max-width:30mm;object-fit:contain;mix-blend-mode:multiply}
.cert__date{margin:0;font-size:3.7mm;color:var(--cert-muted)}
`;

/**
 * The print rules of a document of certificates of one page geometry: no margins, one certificate per sheet. In print a
 * certificate is 1 mm shorter than its sheet: iOS (WebKit through `UIPrintPageRenderer`, the path of `expo-print`) shrinks the
 * page to fit and a certificate exactly as tall as the sheet then spills a fraction of a point, which made a blank sheet after
 * every certificate (seen on the iOS simulator, 23 December 2026). The strip is white paper at the bottom edge. The rules carry
 * an `html` prefix so that they win over the stylesheet's own `.cert` rule wherever they are placed.
 */
export function printPageCss(page: PageGeometry): string {
  return `@page{size:${page.cssSize};margin:0}
@media print{html,body{margin:0!important;padding:0!important;background:#fff!important}html .cert{height:calc(var(--cert-h) - 1mm);break-after:page;page-break-after:always}html .cert:last-child{break-after:auto;page-break-after:auto}}`;
}
