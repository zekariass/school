import { CERTIFICATE_CSS, printPageCss } from './css';
import type { SvgNode } from './designs';
import { medal, SVG_TAGS } from './designs';
import type { CertificateModel } from './model';
import { certificateStyleVars, signatureSlots } from './model';

/** Escapes text for HTML element content and quoted attribute values. Every school- or person-written string goes through it. */
export function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

const ATTRIBUTE_NAME = /^[a-zA-Z][a-zA-Z:-]*$/;

/** Serialises a decoration. Only the known SVG elements and plain attribute names are written; values are escaped. */
export function renderSvg(svg: SvgNode): string {
  if (!(SVG_TAGS as readonly string[]).includes(svg.tag)) return '';
  const attrs = Object.entries(svg.attrs)
    .filter(([name]) => ATTRIBUTE_NAME.test(name) && !name.toLowerCase().startsWith('on') && name.toLowerCase() !== 'href')
    .map(([name, value]) => ` ${name}="${escapeHtml(String(value))}"`)
    .join('');
  const children = (svg.children ?? []).map(renderSvg).join('');
  return `<${svg.tag}${attrs}>${children}</${svg.tag}>`;
}

const DATA_IMAGE = /^data:image\/(jpeg|png|webp);base64,[a-z0-9+/=\s]+$/i;

/**
 * An image address the printed document may load: an `https:` link (a signed media link), a local `file:` copy made by the
 * phone, or an inline JPEG, PNG or WebP. Anything else (a `javascript:` URL, an SVG data URL, plain http) is dropped.
 */
export function safeImageSrc(src: string | null | undefined): string | null {
  if (!src) return null;
  const value = src.trim();
  if (DATA_IMAGE.test(value)) return value.replace(/\s+/g, '');
  try {
    const url = new URL(value);
    return url.protocol === 'https:' || url.protocol === 'file:' ? url.href : null;
  } catch {
    return null;
  }
}

/** The image addresses of one certificate, resolved by the client from the model's media ids. */
export interface CertificateImages {
  logo?: string | null;
  background?: string | null;
  emblem?: string | null;
  signatures?: ReadonlyArray<string | null | undefined>;
}

/** How an image is written: its `src`, or (in a document that shares images) a reference to one stylesheet rule. */
type ImageSource = (src: string) => string;

const inlineSource: ImageSource = (src) => `src="${escapeHtml(src)}"`;

function img(className: string, src: string | null | undefined, source: ImageSource): string {
  const safe = safeImageSrc(src);
  return safe ? `<img class="${className}" ${source(safe)} alt="">` : '';
}

function p(className: string, text: string | null): string {
  return text ? `<p class="${className}">${escapeHtml(text)}</p>` : '';
}

function styleAttribute(model: CertificateModel): string {
  return Object.entries(certificateStyleVars(model))
    .map(([name, value]) => `${name}:${value}`)
    .join(';');
}

/**
 * The markup of one certificate. The web's React component renders exactly this structure (same elements, classes and data
 * attributes), so both clients share `CERTIFICATE_CSS`:
 *
 * ```
 * article.cert[data-design][data-orientation][data-background?][lang][dir][style=vars]
 *   img.cert__background?            div.cert__decoration[aria-hidden]?  (svg)
 *   div.cert__content
 *     header.cert__header            img.cert__logo?  p.cert__school?
 *     div.cert__main                 h2.cert__headline  p.cert__presented  p.cert__name  p.cert__earned
 *                                    p.cert__badge (span.cert__medal[aria-hidden]? span)  p.cert__description?  p.cert__closing?
 *     footer.cert__footer            div.cert__signature x2 (img.cert__signature-art? p.cert__signature-name p.cert__signature-title?)
 *                                    with div.cert__seal between them (img.cert__emblem? p.cert__date?)
 * ```
 */
export function certificateBodyHtml(model: CertificateModel, images: CertificateImages = {}): string {
  return bodyHtml(model, images, inlineSource);
}

function bodyHtml(model: CertificateModel, images: CertificateImages, source: ImageSource): string {
  const background = safeImageSrc(images.background);
  const signature = (index: number | null) => {
    if (index === null) return '<div class="cert__signature"></div>';
    const s = model.signatures[index];
    if (!s) return '<div class="cert__signature"></div>';
    return `<div class="cert__signature">${img('cert__signature-art', images.signatures?.[index], source)}${p('cert__signature-name', s.name)}${p('cert__signature-title', s.title)}</div>`;
  };
  const [left, right] = signatureSlots(model);
  const medalMarkup = model.showBadgeIcon ? `<span class="cert__medal" aria-hidden="true">${renderSvg(medal(model.colors))}</span>` : '';
  return [
    `<article class="cert" data-design="${model.design}" data-orientation="${model.page.orientation}"${background ? ' data-background=""' : ''} lang="${escapeHtml(model.language)}" dir="${model.dir}" style="${escapeHtml(styleAttribute(model))}">`,
    background ? img('cert__background', background, source) : '',
    model.decoration ? `<div class="cert__decoration" aria-hidden="true">${renderSvg(model.decoration)}</div>` : '',
    '<div class="cert__content">',
    `<header class="cert__header">${img('cert__logo', images.logo, source)}${p('cert__school', model.schoolName)}</header>`,
    '<div class="cert__main">',
    `<h2 class="cert__headline">${escapeHtml(model.headline)}</h2>`,
    p('cert__presented', model.presented),
    `<p class="cert__name">${escapeHtml(model.studentName)}</p>`,
    p('cert__earned', model.earned),
    `<p class="cert__badge">${medalMarkup}<span>${escapeHtml(model.badgeName)}</span></p>`,
    p('cert__description', model.description),
    p('cert__closing', model.closing),
    '</div>',
    `<footer class="cert__footer">${signature(left)}<div class="cert__seal">${img('cert__emblem', images.emblem, source)}${p('cert__date', model.dateLine)}</div>${signature(right)}</footer>`,
    '</div>',
    '</article>',
  ].join('');
}

/** A value for CSS `url("...")`: safe addresses only, with the few characters that could end the string or the rule escaped. */
function cssUrl(src: string): string {
  return src.replace(/[\\"'<>\n\r]/g, (c) => `%${c.charCodeAt(0).toString(16).toUpperCase().padStart(2, '0')}`);
}

/**
 * A whole printable document (the phone hands it to the system's print or PDF service): one certificate per sheet, no margins.
 * The page geometry is the first certificate's (a class sheet is one badge, so one template). `title` is a fixed sentence:
 * never a name.
 *
 * Every distinct image is written **once**, as a stylesheet rule (`img[data-img="i0"]{content:url(...)}`), and each certificate's
 * `<img>` refers to it: a class sheet of 200 certificates of one template carries the logo, the background, the emblem and the
 * signatures once instead of 200 times (an inline LARGE background alone is about a megabyte). Chromium and WebKit, the engines
 * of the phones' print services, both draw `content: url()` on an image element.
 */
export function certificateDocumentHtml(
  items: ReadonlyArray<{ model: CertificateModel; images?: CertificateImages }>,
  options: { title: string; extraCss?: string },
): string {
  const first = items[0]?.model;
  const lang = first ? escapeHtml(first.language) : 'en';
  const dir = first?.dir ?? 'ltr';
  const page = first ? printPageCss(first.page) : '';
  const shared = new Map<string, string>();
  const source: ImageSource = (src) => {
    let token = shared.get(src);
    if (!token) {
      token = `i${shared.size}`;
      shared.set(src, token);
    }
    return `data-img="${token}"`;
  };
  const bodies = items.map((item) => bodyHtml(item.model, item.images ?? {}, source)).join('');
  const imageRules = [...shared].map(([src, token]) => `img[data-img="${token}"]{content:url("${cssUrl(src)}")}`).join('\n');
  return `<!doctype html><html lang="${lang}" dir="${dir}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>${escapeHtml(options.title)}</title><style>${page}
html,body{margin:0;padding:0;background:#fff}
${CERTIFICATE_CSS}${options.extraCss ?? ''}
${imageRules}</style></head><body>${bodies}</body></html>`;
}
