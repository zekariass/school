import { SVG_TAGS, type SvgNode } from "@school/certificates";

/**
 * SVG decorations arrive as data (`SvgNode` trees from `@school/certificates`) and become React elements here. Only the
 * known tags are drawn and attribute names follow React's own spelling (`stroke-width` to `strokeWidth`); `aria-*` and
 * `data-*` names stay as they are.
 */

const ATTRIBUTE_NAME = /^[a-zA-Z][a-zA-Z:-]*$/;

/** The React prop name of an SVG attribute, or null for a name that is not drawn (an event handler, a link, an odd name). */
export function svgPropName(attribute: string): string | null {
  if (!ATTRIBUTE_NAME.test(attribute)) return null;
  const lower = attribute.toLowerCase();
  if (lower.startsWith("on") || lower === "href" || lower.startsWith("xlink") || lower === "style") return null;
  if (lower.startsWith("aria-") || lower.startsWith("data-") || lower === "xmlns") return attribute;
  return attribute.replace(/-([a-z])/g, (_, letter: string) => letter.toUpperCase());
}

export function isKnownSvgTag(tag: string): tag is SvgNode["tag"] {
  return (SVG_TAGS as readonly string[]).includes(tag);
}

/** The props of one node, ready for `createElement`. */
export function svgProps(attrs: SvgNode["attrs"]): Record<string, string | number> {
  const out: Record<string, string | number> = {};
  for (const [name, value] of Object.entries(attrs)) {
    const prop = svgPropName(name);
    if (prop) out[prop] = value;
  }
  return out;
}
