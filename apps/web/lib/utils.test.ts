import { describe, expect, it } from "vitest";
import { cn, TEXT_STYLE_NAMES } from "./utils";

describe("cn", () => {
  it("keeps a named text style next to a text colour (they are a size and a colour, not two colours)", () => {
    expect(cn("text-overline uppercase", "text-muted-foreground")).toBe("text-overline uppercase text-muted-foreground");
    expect(cn("text-callout", "text-brand")).toBe("text-callout text-brand");
  });

  it("lets a later named style replace an earlier size", () => {
    expect(cn("text-sm", "text-title1")).toBe("text-title1");
    expect(cn("text-callout", "text-base")).toBe("text-base");
  });

  it("still merges plain colours and the usual classes", () => {
    expect(cn("text-foreground", "text-brand")).toBe("text-brand");
    expect(cn("px-2", "px-4")).toBe("px-4");
  });

  it("knows every named style the tokens generate", async () => {
    const { readFileSync } = await import("node:fs");
    const css = readFileSync(new URL("../../../packages/design-tokens/generated/theme.css", import.meta.url), "utf8");
    const generated = [...css.matchAll(/--text-([a-z0-9]+): /g)].map((match) => match[1]).filter((name) => !/^(xs|sm|base|lg|xl|[2-4]xl)$/.test(name!));
    expect([...TEXT_STYLE_NAMES].sort()).toEqual([...new Set(generated)].sort());
  });
});
