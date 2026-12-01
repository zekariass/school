import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { TypeTile } from "./type-badge";

describe("TypeTile", () => {
  it("is decoration in a tone per type: calm for normal, sunshine for important, coral for urgent and safety", () => {
    for (const type of ["NORMAL", "IMPORTANT", "URGENT", "SAFETY"] as const) {
      const html = renderToStaticMarkup(<TypeTile type={type} />);
      expect(html, type).toContain('aria-hidden="true"');
      expect(html, type).toContain("<svg");
    }
    expect(renderToStaticMarkup(<TypeTile type="URGENT" />)).toContain("coral");
    expect(renderToStaticMarkup(<TypeTile type="SAFETY" />)).toContain("coral");
    expect(renderToStaticMarkup(<TypeTile type="IMPORTANT" />)).toContain("sunshine");
    expect(renderToStaticMarkup(<TypeTile type="NORMAL" />)).toContain("grape");
  });

  it("has a large size for a page header", () => {
    expect(renderToStaticMarkup(<TypeTile type="NORMAL" size="lg" />)).toContain("size-14");
  });
});
