import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import AuthLayout from "@/app/[locale]/(auth)/layout";

// The header and the emergency line need the real app's providers and the API: plain stand-ins.
vi.mock("@/components/site-header", () => ({ SiteHeader: () => <header data-testid="header" /> }));
vi.mock("@/components/auth/emergency-line", () => ({ EmergencyLine: () => <aside data-testid="sign-in-emergency" /> }));

describe("the sign-in layout", () => {
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <AuthLayout params={Promise.resolve({ locale: "en" })}>
        <form data-testid="the-form" />
      </AuthLayout>
    </NextIntlClientProvider>,
  );

  it("always shows where a child who is not signed in can get help, inside the main area next to the form", () => {
    const main = html.slice(html.indexOf('id="main"'));
    expect(main).toContain('data-testid="the-form"');
    expect(main).toContain('data-testid="sign-in-emergency"');
    expect(main.indexOf('data-testid="the-form"')).toBeLessThan(main.indexOf('data-testid="sign-in-emergency"'));
  });

  it("keeps the brand panel and the header", () => {
    expect(html).toContain('data-testid="auth-aside"');
    expect(html).toContain('data-testid="header"');
  });
});
