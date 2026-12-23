import { readFileSync } from "node:fs";
import { Trash2Icon } from "lucide-react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { messages } from "@school/i18n";
import { DialogHeader, DialogIcon } from "./dialog";

describe("the dialog look", () => {
  it("shows the icon tile as decoration, in the brand or the danger tone", () => {
    const brand = renderToStaticMarkup(<DialogIcon icon={Trash2Icon} />);
    expect(brand).toContain('aria-hidden="true"');
    expect(brand).toContain("bg-primary-soft");
    expect(renderToStaticMarkup(<DialogIcon icon={Trash2Icon} tone="danger" />)).toContain("text-destructive");
  });

  it("keeps the header left-aligned with room for the close button", () => {
    const html = renderToStaticMarkup(<DialogHeader>x</DialogHeader>);
    expect(html).toContain("text-start");
    expect(html).toContain("pe-10");
    expect(html).not.toContain("text-center");
  });

  it("takes the close label from the catalog, never a literal", () => {
    const source = readFileSync(new URL("./dialog.tsx", import.meta.url), "utf8");
    expect(source).not.toMatch(/>Close</);
    expect(source).toContain('t("close")');
    expect(messages.en.common.close).toBe("Close");
    expect(messages.am.common.close).toBeTruthy();
  });

  it("makes the close button a 44 px target", () => {
    const source = readFileSync(new URL("./dialog.tsx", import.meta.url), "utf8");
    expect(source).toContain("size-11");
  });
});
