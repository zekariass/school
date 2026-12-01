import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { AuthStage } from "./auth-stage";

function render(locale: "en" | "am") {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]}>
      <AuthStage>
        <form data-testid="the-form" />
      </AuthStage>
    </NextIntlClientProvider>,
  );
}

describe.each(["en", "am"] as const)("the public form page (%s)", (locale) => {
  const html = render(locale);

  it("has one main landmark that holds the form, and a brand panel beside it", () => {
    expect(html.match(/<main[ >]/g)).toHaveLength(1);
    expect(html.indexOf('id="main"')).toBeGreaterThan(html.indexOf('data-testid="auth-aside"'));
    expect(html.slice(html.indexOf('id="main"'))).toContain('data-testid="the-form"');
  });

  it("states the promise in the visitor's language and adds no second h1 to the page", () => {
    expect(html).toContain(messages[locale].marketing.headline);
    expect(html).toContain(messages[locale].marketing.trust.consent);
    expect(html).not.toMatch(/<h1[ >]/);
    expect(html).not.toMatch(/marketing\.[a-zA-Z]+\.[a-zA-Z.]+/);
  });

  it("hides the pictures from assistive technology and uses no photographs", () => {
    expect(html).not.toContain("<img");
    expect(html.match(/aria-hidden="true"/g)!.length).toBeGreaterThan(3);
  });
});
