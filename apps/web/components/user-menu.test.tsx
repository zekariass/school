import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { UserMenu } from "./user-menu";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/family",
}));
vi.mock("@/components/preference-menu", () => ({ PreferenceMenu: () => null }));
vi.mock("@/lib/sign-out", () => ({ signOut: () => undefined }));

function render(name: string, detail?: string) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <UserMenu name={name} {...(detail ? { detail } : {})} />
    </NextIntlClientProvider>,
  );
}

describe("the profile chip", () => {
  it("shows a round avatar with the first letter, the name and the role", () => {
    const html = render("Selam Negese", "Parent");
    expect(html).toContain(">S<");
    expect(html).toContain("Selam Negese");
    expect(html).toContain("Parent");
    expect(html).toContain('aria-label="Account menu"');
  });

  it("takes the first letter of a name in any script", () => {
    expect(render("ዓለም ከበደ")).toContain(">ዓ<");
    expect(render("émile")).toContain(">É<");
  });

  it("shows a neutral dot for an empty name instead of breaking", () => {
    expect(render("  ")).toContain(">•<");
  });
});
