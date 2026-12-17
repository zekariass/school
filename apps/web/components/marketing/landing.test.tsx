import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import LandingPage from "@/app/[locale]/(marketing)/page";
import { MarketingFooter } from "./marketing-footer";
import { MarketingHeader } from "./marketing-header";

// The router and the shared header controls need the real app's providers: plain stand-ins.
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));
vi.mock("@/components/header-controls", () => ({ HeaderControls: () => <div data-testid="controls" /> }));

function render(locale: "en" | "am", node: React.ReactNode) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]}>
      {node}
    </NextIntlClientProvider>,
  );
}

describe.each(["en", "am"] as const)("landing page (%s)", (locale) => {
  const html = render(locale, <LandingPage />);
  const page = render(locale, (
    <>
      <MarketingHeader />
      <LandingPage />
      <MarketingFooter />
    </>
  ));

  it("has exactly one h1, the headline", () => {
    expect(page.match(/<h1[ >]/g)).toHaveLength(1);
    expect(page).toContain(messages[locale].marketing.headline);
  });

  it("shows no missing translation (a missing key renders as its own path)", () => {
    expect(page).not.toMatch(/marketing\.[a-zA-Z]+\.[a-zA-Z.]+/);
    expect(page).not.toContain("MISSING_MESSAGE");
  });

  it("has a target for every anchor the header and footer point to", () => {
    for (const id of ["features", "roles", "safety"]) {
      expect(page).toContain(`id="${id}"`);
      expect(page).toContain(`href="/#${id}"`);
    }
  });

  it("sends each kind of person to the right place, students to their class code", () => {
    const picker = html.slice(html.indexOf('id="role-picker"'), html.indexOf("</ul>", html.indexOf('id="role-picker"')));
    const hrefs = [...picker.matchAll(/href="([^"]+)"/g)].map((m) => m[1]);
    // The class-code sign-in is a whole document load (a plain anchor with the language): its camera policy is its own response's.
    expect(hrefs).toEqual(["/sign-in", "/sign-in", `/${locale}/student-code`, "/sign-in"]);
    expect(html).toContain('href="/connect"');
  });

  it("gives every section a labelled heading and hides the illustrations from assistive technology", () => {
    const labelled = [...html.matchAll(/<section[^>]*aria-labelledby="([^"]+)"/g)].map((m) => m[1]!);
    expect(labelled.length).toBeGreaterThanOrEqual(7);
    for (const id of labelled) expect(html).toContain(`id="${id}"`);
    expect(html.match(/aria-hidden="true"/g)!.length).toBeGreaterThan(10);
  });

  it("makes no claim about people or numbers: the mock-ups use no photos or images", () => {
    expect(html).not.toContain("<img");
  });
});

describe("the header", () => {
  it("offers sign-in and the section anchors, and the footer links the status page", () => {
    const header = render("en", <MarketingHeader />);
    expect(header).toContain('href="/sign-in"');
    expect(header).toContain('data-testid="controls"');
    expect(render("en", <MarketingFooter />)).toContain('href="/status"');
  });
});
