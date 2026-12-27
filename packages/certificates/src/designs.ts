import type { CertificateColors } from './colors';
import type { PageGeometry } from './page';
import type { CertificateDesign } from './types';
import { CERTIFICATE_DESIGNS } from './types';

/** The elements a decoration may use. Decorations are drawn from these constants only: they never carry a text. */
export const SVG_TAGS = ['svg', 'g', 'rect', 'circle', 'ellipse', 'path', 'polygon', 'line'] as const;
export type SvgTag = (typeof SVG_TAGS)[number];

/**
 * One SVG element as data, so that the web can turn it into React elements and the phone into markup (`renderSvg`) from the
 * same source. Attribute names are SVG's own (`stroke-width`, `viewBox`); the web converts them.
 */
export interface SvgNode {
  tag: SvgTag;
  attrs: Record<string, string | number>;
  children?: SvgNode[];
}

export function designOf(value: string): CertificateDesign {
  return (CERTIFICATE_DESIGNS as readonly string[]).includes(value) ? (value as CertificateDesign) : 'CLASSIC';
}

const round = (n: number) => Math.round(n * 100) / 100;

function node(tag: SvgTag, attrs: Record<string, string | number>, children?: SvgNode[]): SvgNode {
  return children ? { tag, attrs, children } : { tag, attrs };
}

/** The points of a star polygon (also a scalloped rosette, with many points and close radii). */
export function starPoints(cx: number, cy: number, outer: number, inner: number, points: number, rotationDeg = -90): string {
  const out: string[] = [];
  for (let i = 0; i < points * 2; i++) {
    const r = i % 2 === 0 ? outer : inner;
    const angle = ((rotationDeg + (i * 180) / points) * Math.PI) / 180;
    out.push(`${round(cx + r * Math.cos(angle))},${round(cy + r * Math.sin(angle))}`);
  }
  return out.join(' ');
}

function frame(inset: number, w: number, h: number, attrs: Record<string, string | number>): SvgNode {
  return node('rect', { x: inset, y: inset, width: round(w - 2 * inset), height: round(h - 2 * inset), fill: 'none', ...attrs });
}

/** The corner ornament of CLASSIC, drawn for the top-left corner and mirrored for the others. */
function classicCorner(c: CertificateColors, transform: string): SvgNode {
  return node('g', { transform }, [
    node('path', { d: 'M 3 22 C 3 10 10 3 22 3', fill: 'none', stroke: c.accent, 'stroke-width': 0.6 }),
    node('path', { d: 'M 6 30 C 6 15 15 6 30 6', fill: 'none', stroke: c.soft, 'stroke-width': 0.5 }),
    node('circle', { cx: 6, cy: 6, r: 2.6, fill: c.gold }),
    node('polygon', { points: starPoints(6, 6, 4.6, 1.2, 4, -45), fill: c.accent }),
    node('circle', { cx: 25, cy: 3, r: 0.8, fill: c.accent }),
    node('circle', { cx: 3, cy: 25, r: 0.8, fill: c.accent }),
  ]);
}

function classic(c: CertificateColors, w: number, h: number): SvgNode[] {
  const i = 9.5;
  return [
    frame(6, w, h, { stroke: c.accent, 'stroke-width': 1.8 }),
    frame(i, w, h, { stroke: c.accent, 'stroke-width': 0.4 }),
    frame(11, w, h, { stroke: c.gold, 'stroke-width': 0.25 }),
    classicCorner(c, `translate(${i} ${i})`),
    classicCorner(c, `translate(${round(w - i)} ${i}) scale(-1 1)`),
    classicCorner(c, `translate(${i} ${round(h - i)}) scale(1 -1)`),
    classicCorner(c, `translate(${round(w - i)} ${round(h - i)}) scale(-1 -1)`),
    // A break in the inner frame at the top, with a star and two dots in it.
    node('line', { x1: round(w / 2 - 12), y1: i, x2: round(w / 2 + 12), y2: i, stroke: c.paper, 'stroke-width': 1.2 }),
    node('polygon', { points: starPoints(w / 2, i, 3.4, 1, 4, -90), fill: c.gold }),
    node('circle', { cx: round(w / 2 - 8), cy: i, r: 0.7, fill: c.accent }),
    node('circle', { cx: round(w / 2 + 8), cy: i, r: 0.7, fill: c.accent }),
  ];
}

function ribbon(c: CertificateColors, w: number, h: number): SvgNode[] {
  return [
    frame(7, w, h, { stroke: c.soft, 'stroke-width': 3 }),
    frame(7, w, h, { stroke: c.accent, 'stroke-width': 0.5 }),
    frame(10.5, w, h, { stroke: c.accent, 'stroke-width': 0.25 }),
    // A sash across the top-right corner.
    node('polygon', { points: `${round(w - 52)},7 ${round(w - 38)},7 ${round(w - 7)},38 ${round(w - 7)},52`, fill: c.accent }),
    node('line', { x1: round(w - 49), y1: 7, x2: round(w - 7), y2: 49, stroke: c.gold, 'stroke-width': 0.6 }),
    node('line', { x1: round(w - 41), y1: 7, x2: round(w - 7), y2: 41, stroke: c.gold, 'stroke-width': 0.6 }),
    // A rosette with two tails in the top-left corner.
    node('polygon', { points: '21,38 28,40 23,62 20.5,57.5 16.5,60', fill: c.accentText }),
    node('polygon', { points: '32,40 39,38 43.5,60 39.5,57.5 37,62', fill: c.accentText }),
    node('polygon', { points: starPoints(30, 30, 15, 13.4, 22), fill: c.accent }),
    node('circle', { cx: 30, cy: 30, r: 11, fill: c.gold }),
    node('circle', { cx: 30, cy: 30, r: 8.6, fill: 'none', stroke: c.paper, 'stroke-width': 0.6 }),
    node('polygon', { points: starPoints(30, 30, 5.4, 2.3, 5), fill: c.paper }),
    node('rect', { x: 10.5, y: round(h - 13.5), width: round(w - 21), height: 3, fill: c.faint }),
  ];
}

/** Stars around the edge, placed as fractions of the page so that both orientations look alike. */
const STARS: ReadonlyArray<[number, number, number, 'gold' | 'accent' | 'soft']> = [
  [0.06, 0.12, 4.2, 'gold'], [0.13, 0.06, 2.4, 'accent'], [0.94, 0.1, 4.6, 'accent'], [0.87, 0.05, 2.2, 'gold'],
  [0.05, 0.88, 3.8, 'accent'], [0.12, 0.95, 2.2, 'gold'], [0.95, 0.9, 4, 'gold'], [0.89, 0.96, 2.4, 'accent'],
  [0.5, 0.035, 2.2, 'gold'], [0.03, 0.5, 2.2, 'soft'], [0.97, 0.5, 2.2, 'soft'], [0.3, 0.05, 1.6, 'accent'],
  [0.7, 0.05, 1.6, 'accent'], [0.3, 0.965, 1.6, 'gold'], [0.7, 0.965, 1.6, 'gold'],
];

const DOTS: ReadonlyArray<[number, number]> = [
  [0.2, 0.04], [0.4, 0.07], [0.6, 0.04], [0.8, 0.07], [0.2, 0.97], [0.45, 0.94], [0.58, 0.97], [0.8, 0.94],
  [0.035, 0.3], [0.035, 0.7], [0.965, 0.3], [0.965, 0.7],
];

function stars(c: CertificateColors, w: number, h: number): SvgNode[] {
  const colour = { gold: c.gold, accent: c.accent, soft: c.soft };
  return [
    node('rect', { x: 8, y: 8, width: round(w - 16), height: round(h - 16), rx: 6, fill: 'none', stroke: c.accent, 'stroke-width': 1.2, 'stroke-dasharray': '3 2.2' }),
    node('rect', { x: 11.5, y: 11.5, width: round(w - 23), height: round(h - 23), rx: 4, fill: 'none', stroke: c.soft, 'stroke-width': 0.6 }),
    ...DOTS.map(([x, y]) => node('circle', { cx: round(x * w), cy: round(y * h), r: 0.9, fill: c.soft })),
    ...STARS.map(([x, y, r, key], index) =>
      node('polygon', { points: starPoints(x * w, y * h, r, r * 0.45, 5, -90 + index * 11), fill: colour[key] }),
    ),
  ];
}

/** The width of MODERN's side band; the stylesheet keeps the content clear of it. */
export const MODERN_BAND_MM = 30;

function modern(c: CertificateColors, w: number, h: number): SvgNode[] {
  return [
    node('rect', { x: 0, y: 0, width: MODERN_BAND_MM, height: h, fill: c.accent }),
    node('rect', { x: MODERN_BAND_MM, y: 0, width: 2.5, height: h, fill: c.gold }),
    node('circle', { cx: 15, cy: round(h * 0.22), r: 8, fill: 'none', stroke: c.paper, 'stroke-width': 0.8, 'stroke-opacity': 0.45 }),
    node('circle', { cx: 15, cy: round(h * 0.22), r: 3.6, fill: c.gold }),
    node('circle', { cx: 15, cy: round(h - 34), r: 11, fill: 'none', stroke: c.paper, 'stroke-width': 0.6, 'stroke-opacity': 0.35 }),
    node('circle', { cx: 15, cy: round(h - 34), r: 6.5, fill: 'none', stroke: c.paper, 'stroke-width': 0.6, 'stroke-opacity': 0.35 }),
    node('path', { d: `M ${round(w - 42)} 10 H ${round(w - 10)} V 42`, fill: 'none', stroke: c.accent, 'stroke-width': 0.8 }),
    node('path', { d: `M 44 ${round(h - 10)} H 76`, fill: 'none', stroke: c.soft, 'stroke-width': 0.8 }),
  ];
}

/**
 * The decoration of a built-in design for one page, or null for PLAIN. The root is an `svg` whose user unit is the
 * millimetre and whose viewBox is the page, so it lies exactly over the certificate.
 */
export function decoration(design: string, colors: CertificateColors, page: PageGeometry): SvgNode | null {
  const w = page.widthMm;
  const h = page.heightMm;
  const shapes = {
    CLASSIC: () => classic(colors, w, h),
    RIBBON: () => ribbon(colors, w, h),
    STARS: () => stars(colors, w, h),
    MODERN: () => modern(colors, w, h),
    PLAIN: () => null,
  }[designOf(design)]();
  if (!shapes) return null;
  return node(
    'svg',
    { xmlns: 'http://www.w3.org/2000/svg', viewBox: `0 0 ${w} ${h}`, width: '100%', height: '100%', 'aria-hidden': 'true', focusable: 'false' },
    shapes,
  );
}

/** The medal drawn before the badge's name (the badge's own icon is the app's, not the certificate's). */
export function medal(colors: CertificateColors): SvgNode {
  return node('svg', { xmlns: 'http://www.w3.org/2000/svg', viewBox: '0 0 24 24', width: '100%', height: '100%', 'aria-hidden': 'true', focusable: 'false' }, [
    node('polygon', { points: '6,1.5 10.5,1.5 13,9.5 8.5,9.5', fill: colors.accent }),
    node('polygon', { points: '13.5,1.5 18,1.5 15.5,9.5 11,9.5', fill: colors.accentText }),
    node('circle', { cx: 12, cy: 15.5, r: 7, fill: colors.gold, stroke: colors.accentText, 'stroke-width': 0.8 }),
    node('polygon', { points: starPoints(12, 15.6, 4, 1.7, 5), fill: colors.paper }),
  ]);
}
