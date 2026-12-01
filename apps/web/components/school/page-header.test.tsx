import { SmileIcon } from "lucide-react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { PageContainer, PageHeader, pageContainerClass } from "./page-header";

describe("the admin page frame", () => {
  it("gives wide and narrow pages a width and no auto margins, so every page starts at the same edge", () => {
    expect(pageContainerClass("wide")).toContain("max-w-6xl");
    expect(pageContainerClass("narrow")).toContain("max-w-4xl");
    expect(pageContainerClass("wide")).not.toContain("mx-auto");
    expect(renderToStaticMarkup(<PageContainer size="narrow">x</PageContainer>)).toContain("max-w-4xl");
  });

  it("keeps one h1 and hides the section icon from the reading order", () => {
    const html = renderToStaticMarkup(<PageHeader title="Students" description="Everyone" icon={SmileIcon} actions={<button>Add</button>} />);
    expect(html.match(/<h1/g)).toHaveLength(1);
    expect(html).toContain('aria-hidden="true"');
    expect(html).toContain("<svg");
  });

  it("renders without an icon as before", () => {
    const html = renderToStaticMarkup(<PageHeader title="Students" />);
    expect(html).not.toContain("<svg");
    expect(html).toContain("Students");
  });
});
