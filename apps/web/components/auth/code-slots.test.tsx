import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { AuthCardTitle } from "./auth-card-title";
import { CodeSlots } from "./code-slots";
import { KeyRoundIcon } from "lucide-react";

const render = (value: string, groups: number[], extra: Record<string, unknown> = {}) =>
  renderToStaticMarkup(<CodeSlots value={value} groups={groups} onChange={() => undefined} id="c" data-testid="c" {...extra} />);

describe("CodeSlots", () => {
  it("draws one box per character in groups and fills them from the value", () => {
    const html = render("AB3CD-9", [5, 5]);
    expect(html.match(/<span[^>]*data-filled/g)).toHaveLength(6);
    expect(html.match(/font-mono text-xl/g)).toHaveLength(10);
    expect(html).toContain("–");
  });

  it("keeps the real input as the single source: the whole code appears once, boxes are hidden from assistive technology", () => {
    const html = render("AB3CD-9EF2K", [5, 5]);
    expect(html.match(/AB3CD-9EF2K/g)).toHaveLength(1);
    expect(html).toContain('aria-hidden="true"');
    expect(html.match(/<input/g)).toHaveLength(1);
  });

  it("passes the input's own attributes through (autofill, mode, test id) and marks an invalid or disabled field", () => {
    const html = render("12", [6], { autoComplete: "one-time-code", inputMode: "numeric", invalid: true, disabled: true });
    expect(html).toContain('autoComplete="one-time-code"');
    expect(html).toContain('inputMode="numeric"');
    expect(html).toContain('aria-invalid="true"');
    expect(html).toContain("disabled");
    expect(html).toContain("border-destructive");
  });

  it("shows only letters and digits in the boxes, upper-cased", () => {
    const html = render("ab-3", [4], {});
    expect(html.match(/>[A-Z0-9]</g)).toEqual([">A<", ">B<", ">3<"]);
  });
});

describe("AuthCardTitle", () => {
  it("renders one h1 with the title and a decorative icon", () => {
    const html = renderToStaticMarkup(<AuthCardTitle icon={KeyRoundIcon} title="Connect" description="Enter the code" />);
    expect(html).toContain('aria-level="1"');
    expect(html).toContain("Connect");
    expect(html).toContain("Enter the code");
    expect(html).toContain('aria-hidden="true"');
  });
});
