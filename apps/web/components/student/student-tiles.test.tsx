import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { mk } from "@/lib/messaging/keys";
import { StudentTiles } from "./student-tiles";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));

const render = (showPortfolio: boolean, locale: "en" | "am" = "en", client = new QueryClient()) =>
  renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]}>
      <QueryClientProvider client={client}>
        <StudentTiles showPortfolio={showPortfolio} />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );

describe("the student's tiles", () => {
  it("offers portfolio, messages and calendar to a student who belongs to a school, with a hint each", () => {
    const html = render(true);
    expect([...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1])).toEqual(["/portfolio", "/messages", "/calendar"]);
    expect(html).toContain('data-testid="student-portfolio-link"');
    expect(html).toContain(messages.en.school.studentApp.tiles.portfolio);
  });

  it("leaves the portfolio out for a student who is not in a school yet", () => {
    const html = render(false);
    expect([...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1])).toEqual(["/messages", "/calendar"]);
    expect(html).not.toContain("student-portfolio-link");
  });

  it("offers no messages while student messaging is off in the student's school", () => {
    const client = new QueryClient();
    client.setQueryData(["me"], { memberships: [{ type: "STUDENT", schoolId: "s1", schoolName: "Sunrise" }], scopes: [] });
    client.setQueryData(mk.capabilities("s1"), { studentMessagingEnabled: false });
    const html = render(true, "en", client);
    expect([...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1])).toEqual(["/portfolio", "/calendar"]);
  });

  it("is translated and hides its icons from assistive technology", () => {
    const html = render(true, "am");
    expect(html).toContain(messages.am.school.studentApp.tiles.messages);
    expect(html).not.toMatch(/school\.studentApp\.tiles/);
    expect(html.match(/aria-hidden="true"/g)!.length).toBeGreaterThanOrEqual(3);
  });
});
