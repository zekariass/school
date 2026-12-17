import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { StudentNav } from "./student-nav";

let pathname = "/student-app";
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => pathname,
}));

function render(locale: "en" | "am" = "en") {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]}>
      <QueryClientProvider client={new QueryClient()}>
        <StudentNav />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the student navigation pills", () => {
  it("links the student's five places, each with an icon, in either language", () => {
    pathname = "/student-app";
    for (const locale of ["en", "am"] as const) {
      const html = render(locale);
      expect([...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1])).toEqual(["/student-app", "/points", "/portfolio", "/messages", "/calendar"]);
      expect(html.match(/<svg/g)).toHaveLength(5);
    }
    expect(render("en")).toContain("Messages");
    expect(render("en")).toContain("Points");
  });

  it("keeps home for the feed only (points have their own pill), and marks exactly one pill as the current page", () => {
    for (const [path, href] of [["/student-app", "/student-app"], ["/points", "/points"], ["/portfolio/items/s/i", "/portfolio"], ["/messages/x", "/messages"]] as const) {
      pathname = path;
      const html = render();
      expect(html.match(/aria-current="page"/g)).toHaveLength(1);
      expect(html.slice(html.indexOf('aria-current="page"') - 80, html.indexOf('aria-current="page"'))).toContain(`href="${href}"`);
    }
  });

  it("keeps every pill on one row that scrolls on a phone", () => {
    expect(render()).toContain("flex-nowrap");
  });
});
