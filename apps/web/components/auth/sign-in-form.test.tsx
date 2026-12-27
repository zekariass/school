import { messages } from "@school/i18n";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { CodeStep, DestinationStep } from "@/app/[locale]/(auth)/sign-in/sign-in-form";
import { metaQuery } from "@/lib/meta-query";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));
vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams() }));
vi.mock("@/components/use-phone-country", () => ({
  usePhoneCountry: () => ({ countries: [], country: undefined, regionCode: undefined, showPicker: false, loading: false, select: () => undefined }),
}));

const en = messages.en;
/** `GET /meta` answered: email codes are offered only while the server can send email. */
const wrap = (node: React.ReactNode, emailDeliveryAvailable = true) => {
  const client = new QueryClient();
  client.setQueryData(metaQuery.queryKey, { emailDeliveryAvailable } as never);
  return renderToStaticMarkup(
    <QueryClientProvider client={client}>
      <NextIntlClientProvider locale="en" messages={en}>
        {node}
      </NextIntlClientProvider>
    </QueryClientProvider>,
  );
};
/** The markup writes an apostrophe as an entity. */
const esc = (text: string) => text.replaceAll("'", "&#x27;");
const noop = () => undefined;

const form = (method: "phone" | "email", emailDeliveryAvailable = true) =>
  wrap(<DestinationStep method={method} onMethodChange={noop} onSent={noop} onUsePassword={noop} />, emailDeliveryAvailable);

const code = (destination: React.ComponentProps<typeof CodeStep>["step"]["destination"]) =>
  wrap(
    <CodeStep
      step={{ name: "code", destination, expiresAt: 0, resendAt: 0 }}
      onResent={noop}
      onChangeNumber={noop}
      onSecondFactor={noop}
    />,
  );

describe("the sign-in form", () => {
  it("asks for a phone number first and offers email instead", () => {
    const html = form("phone");
    expect(html).toContain('type="tel"');
    expect(html).not.toContain('type="email"');
    expect(html).toContain(en.auth.useEmail);
    expect(html).not.toContain(en.auth.usePhone);
  });

  it("offers no email when the server cannot send email (GET /meta), and still lets an email form go back", () => {
    const html = form("phone", false);
    expect(html).toContain('type="tel"');
    expect(html).not.toContain(en.auth.useEmail);
    expect(form("email", false)).toContain(en.auth.usePhone);
  });

  it("swaps the phone field for an email field", () => {
    const html = form("email");
    expect(html).toContain('type="email"');
    expect(html).toContain('autoComplete="email"');
    expect(html).toContain('autoCapitalize="none"');
    expect(html).not.toContain('type="tel"');
    expect(html).toContain(en.auth.emailAddress);
    expect(html).toContain(esc(en.auth.signInSubtitleEmail));
    expect(html).toContain(en.auth.usePhone);
  });

  it("names the email on the code step and offers to change it", () => {
    const html = code({ method: "email", email: "parent@example.org" });
    expect(html).toContain("we sent to parent@example.org");
    expect(html).toContain(en.auth.changeEmail);
    expect(html).not.toContain(en.auth.changeNumber);
  });

  it("names the number on the code step and offers to change it", () => {
    const html = code({ method: "phone", phone: "+251911234567", country: "ET" });
    expect(html).toContain("we sent to +251911234567");
    expect(html).toContain(en.auth.changeNumber);
    expect(html).not.toContain(en.auth.changeEmail);
  });
});
