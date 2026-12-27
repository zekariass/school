import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { tk } from "@/lib/translation/queries";
import { TranslatableText } from "./translatable-text";

const SCHOOL = "sch-1";
const AREAS = { feed: true, messaging: false, announcements: true, calendar: true, assignments: true };

function render(ui: React.ReactNode, capabilities: object | null) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false, staleTime: Infinity } } });
  if (capabilities) client.setQueryData(tk.capabilities(SCHOOL), capabilities);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{ui}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const text = (over: Partial<React.ComponentProps<typeof TranslatableText>> = {}) => (
  <TranslatableText
    area="feed"
    schoolId={SCHOOL}
    allowed
    itemKey="post-1"
    sourceLanguage="fr"
    translate={async () => ({ body: "x", targetLanguage: "en", machineTranslated: true })}
    text="Bonjour à tous"
    render={(body, lang) => (
      <p lang={lang} data-testid="body">
        {body}
      </p>
    )}
    {...over}
  />
);

describe("the Translate line", () => {
  it("shows the original text and a named Translate button when the area is on", () => {
    const html = render(text(), { provider: "google", languages: ["fr", "en"], defaultLanguage: "en", areas: AREAS });
    expect(html).toContain('lang="fr"');
    expect(html).toContain("Bonjour à tous");
    expect(html).toContain('data-testid="translate-button"');
    expect(html).toContain('aria-label="Translate this text"');
    expect(html).toContain(">Translate<");
    expect(html).toContain('aria-live="polite"');
    // One possible target: a plain button, no menu.
    expect(html).not.toContain('aria-haspopup="menu"');
  });

  it("opens a language menu when several targets are offered", () => {
    const html = render(text(), { provider: "openai", languages: ["fr", "en", "de"], defaultLanguage: "en", areas: AREAS });
    expect(html).toContain('aria-haspopup="menu"');
  });

  it("shows nothing but the text when the area is off, there is no provider, the item does not allow it or nothing is known yet", () => {
    for (const html of [
      render(text({ area: "messaging" }), { provider: "google", languages: ["fr", "en"], defaultLanguage: "en", areas: AREAS }),
      render(text(), { provider: null, languages: ["fr", "en"], defaultLanguage: "en", areas: { ...AREAS, feed: false } }),
      render(text({ allowed: false }), { provider: "google", languages: ["fr", "en"], defaultLanguage: "en", areas: AREAS }),
      render(text({ sourceLanguage: "en" }), { provider: "google", languages: ["en"], defaultLanguage: "en", areas: AREAS }),
      render(text(), null),
    ]) {
      expect(html).toContain("Bonjour à tous");
      expect(html).not.toContain("translate-control");
      expect(html).not.toContain("Translate");
    }
  });
});
