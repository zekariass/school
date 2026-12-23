import { CERTIFICATE_DESIGNS, certificateColors, decoration, medal, pageGeometry, type SvgNode } from "@school/certificates";
import { describe, expect, it } from "vitest";
import { isKnownSvgTag, svgPropName, svgProps } from "./svg";

describe("svgPropName", () => {
  it("turns SVG attribute names into React's", () => {
    expect(svgPropName("stroke-width")).toBe("strokeWidth");
    expect(svgPropName("stroke-dasharray")).toBe("strokeDasharray");
    expect(svgPropName("stroke-opacity")).toBe("strokeOpacity");
    expect(svgPropName("viewBox")).toBe("viewBox");
    expect(svgPropName("fill")).toBe("fill");
  });

  it("keeps aria, data and the namespace as they are", () => {
    expect(svgPropName("aria-hidden")).toBe("aria-hidden");
    expect(svgPropName("data-x")).toBe("data-x");
    expect(svgPropName("xmlns")).toBe("xmlns");
  });

  it("draws nothing for handlers, links, styles and odd names", () => {
    for (const name of ["onclick", "onLoad", "href", "xlink:href", "style", "1x", "a b", 'x"y']) expect(svgPropName(name), name).toBeNull();
  });
});

describe("svgProps and the tags", () => {
  it("converts every attribute of every built-in decoration, and each name is a known React prop (no dashes left)", () => {
    const seen = new Set<string>();
    const visit = (node: SvgNode) => {
      expect(isKnownSvgTag(node.tag)).toBe(true);
      for (const name of Object.keys(svgProps(node.attrs))) seen.add(name);
      node.children?.forEach(visit);
    };
    const colors = certificateColors("GRAPE");
    for (const design of CERTIFICATE_DESIGNS) {
      const node = decoration(design, colors, pageGeometry("A4", "LANDSCAPE"));
      if (node) visit(node);
    }
    visit(medal(colors));
    for (const name of seen) expect(name, name).not.toMatch(/-(?!hidden)/);
    expect(seen.has("strokeWidth")).toBe(true);
  });

  it("knows only the tags of the drawing package", () => {
    expect(isKnownSvgTag("rect")).toBe(true);
    expect(isKnownSvgTag("script")).toBe(false);
    expect(isKnownSvgTag("foreignObject")).toBe(false);
  });
});
