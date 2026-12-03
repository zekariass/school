import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { fk } from "@/lib/fees/queries";
import { dk } from "@/lib/tutor-directory/queries";
import { FamilyNav } from "./family-nav";

let pathname = "/family";
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => pathname,
}));

function render(hasFees = false, directory?: { enabled: boolean; mayUse: boolean }) {
  const client = new QueryClient();
  if (directory) client.setQueryData(dk.capabilities, directory);
  if (hasFees) client.setQueryData(fk.familyAny, true);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <FamilyNav />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the family navigation pills", () => {
  it("links the six places of a guardian, each with an icon", () => {
    pathname = "/family";
    const html = render();
    const hrefs = [...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1]);
    expect(hrefs).toEqual(["/family", "/family/portfolio", "/announcements", "/messages", "/calendar", "/family/consent"]);
    expect(html.match(/<svg/g)).toHaveLength(6);
  });

  it("marks exactly one pill as the current page, in the soft brand colour", () => {
    pathname = "/messages/abc";
    const html = render();
    expect(html.match(/aria-current="page"/g)).toHaveLength(1);
    const current = html.slice(html.indexOf('aria-current="page"') - 80, html.indexOf('aria-current="page"') + 260);
    expect(current).toContain('href="/messages"');
    expect(current).toContain("bg-accent");
  });

  it("does not mark My children as current on a sub-page of the family area", () => {
    pathname = "/family/portfolio";
    const html = render();
    expect(html.match(/aria-current="page"/g)).toHaveLength(1);
    expect(html.slice(html.indexOf('aria-current="page"') - 80, html.indexOf('aria-current="page"'))).toContain('href="/family/portfolio"');
  });

  it("adds a Fees pill only for a family that has invoices", () => {
    pathname = "/family/fees";
    const html = render(true);
    expect([...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1])).toEqual(["/family", "/family/portfolio", "/family/fees", "/announcements", "/messages", "/calendar", "/family/consent"]);
    expect(html.slice(html.indexOf('aria-current="page"') - 80, html.indexOf('aria-current="page"'))).toContain('href="/family/fees"');
    expect(render(false)).not.toContain("/family/fees");
  });

  it("adds a tutor directory pill only when the API says the person may use it", () => {
    pathname = "/tutor-directory";
    const html = render(false, { enabled: true, mayUse: true });
    expect(html.slice(html.indexOf('aria-current="page"') - 80, html.indexOf('aria-current="page"'))).toContain('href="/tutor-directory"');
    expect(html).toContain(messages.en.tutorDirectory.title);
    expect(render(false, { enabled: true, mayUse: false })).not.toContain("/tutor-directory");
    expect(render(false, { enabled: false, mayUse: false })).not.toContain("/tutor-directory");
    expect(render(false)).not.toContain("/tutor-directory");
  });

  it("scrolls sideways instead of wrapping on a phone", () => {
    expect(render()).toContain("flex-nowrap");
  });
});
