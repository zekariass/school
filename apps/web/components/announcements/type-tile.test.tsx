import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { TypeTile } from "./type-badge";

describe("TypeTile", () => {
  it("is decoration in a tone per type: the brand for normal, warning for important, danger for urgent and safety", () => {
    for (const type of ["NORMAL", "IMPORTANT", "URGENT", "SAFETY"] as const) {
      const html = renderToStaticMarkup(<TypeTile type={type} />);
      expect(html, type).toContain('aria-hidden="true"');
      expect(html, type).toContain("<svg");
    }
    expect(renderToStaticMarkup(<TypeTile type="URGENT" />)).toContain("bg-danger-soft");
    expect(renderToStaticMarkup(<TypeTile type="SAFETY" />)).toContain("bg-danger-soft");
    expect(renderToStaticMarkup(<TypeTile type="IMPORTANT" />)).toContain("bg-warning-soft");
    expect(renderToStaticMarkup(<TypeTile type="NORMAL" />)).toContain("bg-primary-soft");
  });

  it("has a large size for a page header", () => {
    expect(renderToStaticMarkup(<TypeTile type="NORMAL" size="lg" />)).toContain("size-14");
  });
});
