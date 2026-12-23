import { readFileSync, readdirSync } from "node:fs";
import { InboxIcon } from "lucide-react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { Badge } from "./badge";
import { buttonVariants } from "./button";
import { Card } from "./card";
import { ChipCheck } from "./chip";
import { Input } from "./input";
import { Notice } from "./notice";
import { Skeleton } from "./skeleton";
import { Tabs, TabsList, TabsTrigger } from "./tabs";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableNumberCell, TableRow } from "./table";
import { Textarea } from "./textarea";

const html = (node: React.ReactNode) => renderToStaticMarkup(node);

describe("the new look of the shared primitives", () => {
  it("makes buttons radius 6, bold, 48 px and growing with a wrapped label", () => {
    const classes = buttonVariants({});
    expect(classes).toContain("rounded-md");
    expect(classes).toContain("min-h-12");
    expect(classes).toContain("font-bold");
    expect(classes).toContain("whitespace-normal");
    expect(classes).not.toContain("rounded-full");
    expect(classes).not.toContain("rounded-xl");
    expect(classes).not.toMatch(/shadow-/);
    expect(classes).not.toContain("whitespace-nowrap");
  });

  it("has the three sizes of the design: 56, 48 and 40", () => {
    expect(buttonVariants({ size: "lg" })).toContain("min-h-14");
    expect(buttonVariants({ size: "default" })).toContain("min-h-12");
    expect(buttonVariants({ size: "sm" })).toContain("min-h-10");
    expect(buttonVariants({ size: "icon" })).toContain("size-12");
  });

  it("draws the four variants: solid primary, raised with a strong border, text-only brand, soft red with a red border", () => {
    expect(buttonVariants({ variant: "default" })).toContain("bg-primary text-primary-foreground");
    for (const variant of ["outline", "secondary"] as const) {
      const classes = buttonVariants({ variant });
      expect(classes).toContain("bg-raised");
      expect(classes).toContain("border-[1.5px] border-border-strong");
    }
    const ghost = buttonVariants({ variant: "ghost" });
    expect(ghost).toContain("text-brand");
    expect(ghost).not.toContain("border-[1.5px]");
    const destructive = buttonVariants({ variant: "destructive" });
    expect(destructive).toContain("bg-danger-soft");
    expect(destructive).toContain("border-destructive");
  });

  it("makes fields raised, 48 px, radius 6, with a 1.5 px control border, a 2 px focus border and a 2 px danger border", () => {
    for (const markup of [html(<Input />), html(<Textarea />)]) {
      expect(markup).toContain("rounded-md");
      expect(markup).toContain("bg-raised");
      expect(markup).toContain("border-[1.5px]");
      expect(markup).toContain("border-input");
      expect(markup).toContain("focus-visible:border-2");
      expect(markup).toContain("aria-invalid:border-destructive");
      expect(markup).not.toMatch(/shadow-/);
    }
    expect(html(<Input />)).toContain("h-12");
  });

  it("makes a card flat: a hairline border, radius 8, no shadow", () => {
    const markup = html(<Card />);
    expect(markup).toContain("rounded-lg");
    expect(markup).toContain("border");
    expect(markup).not.toMatch(/shadow-/);
  });

  it("makes badges radius 4 with soft tones, and a dot on the status tones only", () => {
    expect(html(<Badge>New</Badge>)).toContain("rounded-sm");
    expect(html(<Badge>New</Badge>)).not.toContain("rounded-full");
    for (const variant of ["success", "warning", "info", "destructive"] as const) {
      const markup = html(<Badge variant={variant}>x</Badge>);
      expect(markup).toContain(`before:bg-${variant === "destructive" ? "danger" : variant}-fill`);
      expect(markup).toContain(`bg-${variant === "destructive" ? "danger" : variant}-soft`);
    }
    expect(html(<Badge variant="secondary">x</Badge>)).not.toContain("before:");
  });

  it("makes a notice a soft tone fill with a 4 px start bar, radius 4, a decorative icon, a title and an action", () => {
    const markup = html(
      <Notice tone="warning" title="Careful" role="alert" action={<button>Fix</button>}>
        Check the dates.
      </Notice>,
    );
    expect(markup).toContain("bg-warning-soft");
    expect(markup).toContain("border-s-4");
    expect(markup).toContain("border-warning-fill");
    expect(markup).toContain("rounded-sm");
    expect(markup).toContain('role="alert"');
    expect(markup).toContain('aria-hidden="true"');
    expect(markup).toContain("Careful");
    expect(markup).toContain("Check the dates.");
    expect(markup).toContain("Fix");
    expect(html(<Notice icon={InboxIcon}>x</Notice>)).toContain("<svg");
  });

  it("styles the segmented tabs as a raised track with a strong 1.5 px border and a solid primary selected segment", () => {
    const markup = html(
      <Tabs defaultValue="a">
        <TabsList>
          <TabsTrigger value="a">A</TabsTrigger>
        </TabsList>
      </Tabs>,
    );
    expect(markup).toContain("border-[1.5px]");
    expect(markup).toContain("border-border-strong");
    expect(markup).toContain("bg-raised");
    expect(markup).toContain("data-[state=active]:bg-primary");
    expect(markup).toContain("data-[state=active]:text-primary-foreground");
  });

  it("styles the line tabs with a primary underline under the active tab", () => {
    const markup = html(
      <Tabs defaultValue="a">
        <TabsList variant="line">
          <TabsTrigger value="a">A</TabsTrigger>
        </TabsList>
      </Tabs>,
    );
    expect(markup).toContain("after:bg-primary");
    expect(markup).toContain("data-[state=active]:after:opacity-100");
  });

  it("draws a table as a bordered surface with a raised header of overline labels and 56 px rows", () => {
    const markup = html(
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Name</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          <TableRow>
            <TableCell>Aster</TableCell>
          </TableRow>
        </TableBody>
      </Table>,
    );
    expect(markup).toContain("rounded-lg border bg-card");
    expect(markup).toContain("bg-raised");
    expect(markup).toContain("text-overline");
    expect(markup).toContain("uppercase");
    expect(markup).toContain("h-14");
    expect(markup).toContain("hover:bg-pressed");
  });

  it("sets a number cell at the end of the line with tabular figures in the heading face", () => {
    const markup = html(
      <table>
        <tbody>
          <tr>
            <TableNumberCell className="font-bold">1,250</TableNumberCell>
            <TableCell>Aster</TableCell>
          </tr>
        </tbody>
      </table>,
    );
    const cell = markup.match(/<td[^>]*data-slot="table-number-cell"[^>]*>/)?.[0] ?? "";
    expect(cell).toContain("text-end");
    expect(cell).toContain("font-heading");
    expect(cell).toContain("tabular-nums");
    expect(cell).toContain("font-bold");
    expect(cell).toContain("h-14");
    expect(markup.match(/<td[^>]*data-slot="table-cell"[^>]*>/)?.[0] ?? "").not.toContain("tabular-nums");
  });

  it("keeps the skeleton quiet: the pressed tone, not the brand tint", () => {
    expect(html(<Skeleton />)).toContain("bg-pressed");
  });
});

describe("the primitives carry no shadow, capsule or palette scale", () => {
  const dir = new URL(".", import.meta.url);
  const sources = readdirSync(dir).filter((name) => name.endsWith(".tsx") && !name.includes(".test."));

  it.each(sources)("%s", (name) => {
    const source = readFileSync(new URL(name, dir), "utf8");
    expect(source, "no shadow").not.toMatch(/\bshadow-(xs|sm|md|lg|xl|2xl|inner)\b|"shadow"|\sshadow\s/);
    expect(source, "no palette scale").not.toMatch(/-(meadow|sunshine|grape|coral|sky|slate)-\d/);
    expect(source, "no text-primary (the fill is not a text colour)").not.toMatch(/text-primary(?!-)/);
    // Capsules are for dots, counters and the switch only.
    if (name !== "switch.tsx" && name !== "badge.tsx") expect(source).not.toContain("rounded-full");
  });
});

describe("ChipCheck", () => {
  it("marks a selected chip with a decorative check and nothing otherwise", () => {
    const on = html(<ChipCheck selected />);
    expect(on).toContain("<svg");
    expect(on).toContain('aria-hidden="true"');
    expect(on).toContain('data-slot="chip-check"');
    expect(html(<ChipCheck selected={false} />)).toBe("");
  });
});
