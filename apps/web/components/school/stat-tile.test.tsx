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

  it("has a tone for every palette colour with a dark variant", () => {
    for (const [name, classes] of Object.entries(TILE_TONES)) expect(classes, name).toContain("dark:");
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
