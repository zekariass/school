import { createElement } from "react";
import type { SvgNode } from "@school/certificates";
import { isKnownSvgTag, svgProps } from "@/lib/certificates/svg";

/** One SVG node of a certificate's decoration as React elements. Unknown tags draw nothing. */
export function SvgTree({ node }: { node: SvgNode }) {
  return draw(node, "0");
}

function draw(node: SvgNode, key: string): React.ReactNode {
  if (!isKnownSvgTag(node.tag)) return null;
  return createElement(node.tag, { key, ...svgProps(node.attrs) }, ...(node.children ?? []).map((child, index) => draw(child, `${key}.${index}`)));
}
