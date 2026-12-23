import { SmileIcon } from "lucide-react";
import { renderToStaticMarkup } from "react-dom/server";
import { NextIntlClientProvider } from "next-intl";
import { describe, expect, it } from "vitest";
import { messages } from "@school/i18n";
import { EmptyNotice } from "@/components/console/states";
import { StatTile, TILE_TONES } from "./stat-tile";

describe("StatTile", () => {
  it("shows the number, its label and a decorative icon chip in the chosen tone", () => {
    const html = renderToStaticMarkup(<StatTile icon={SmileIcon} tone="sky" value={12} label="Students" testId="n" />);
    expect(html).toMatch(/data-testid="n"[^>]*>12</);
    expect(html).toContain("Students");
    expect(html).toContain('aria-hidden="true"');
    expect(html).toContain(TILE_TONES.sky);
  });

  it("takes every tone from the theme's soft fills and text tones (no palette scale, so light and dark follow by themselves)", () => {
    for (const [name, classes] of Object.entries(TILE_TONES)) {
      expect(classes, name).toMatch(/bg-(primary|info|warning|success|danger)-soft/);
      expect(classes, name).not.toMatch(/-(50|100|200|300|400|500|600|700|800|900)\b/);
    }
  });

  it("puts the label as an overline above the numeral", () => {
    const html = renderToStaticMarkup(<StatTile icon={SmileIcon} value={3} label="Absent" />);
    expect(html.indexOf("Absent")).toBeLessThan(html.indexOf(">3<"));
    expect(html).toContain("uppercase");
    expect(html).toContain("text-numeral");
  });
});

describe("EmptyNotice", () => {
  const render = (node: React.ReactNode) =>
    renderToStaticMarkup(
      <NextIntlClientProvider locale="en" messages={messages.en}>
        {node}
      </NextIntlClientProvider>,
    );

  it("keeps the sentence as a status, adds a decorative icon and an optional action", () => {
    const html = render(<EmptyNotice action={<button>Add one</button>}>Nothing here yet.</EmptyNotice>);
    expect(html).toContain('role="status"');
    expect(html).toContain("Nothing here yet.");
    expect(html).toContain("<svg");
    expect(html).toContain("Add one");
    expect(render(<EmptyNotice>Just text</EmptyNotice>)).not.toContain("<button");
  });
});
