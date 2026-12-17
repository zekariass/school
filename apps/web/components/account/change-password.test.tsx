import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ChangePasswordForm } from "./change-password-form";
import { PasswordChangeRequired } from "./password-change-required";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a>,
  useRouter: () => ({ push: () => undefined, refresh: () => undefined }),
  usePathname: () => "/en/student-app",
}));
vi.mock("@/components/site-header", () => ({ SiteHeader: () => <header /> }));

function render(node: React.ReactNode) {
  const client = new QueryClient();
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the change-password form", () => {
  it("asks for the current password only when the account has one", () => {
    const changing = render(<ChangePasswordForm hasPassword submitLabel="Change" onDone={() => undefined} />);
    expect(changing).toContain("Current password");
    expect(changing).toContain(`autoComplete="current-password"`);
    const setting = render(<ChangePasswordForm hasPassword={false} submitLabel="Set" onDone={() => undefined} />);
    expect(setting).not.toContain("Current password");
    expect(setting).toContain("New password");
    expect(setting).toContain("Type the new password again");
  });

  it("uses password fields with a labelled show button and the API's minimum in the hint", () => {
    const html = render(<ChangePasswordForm hasPassword submitLabel="Change" onDone={() => undefined} />);
    expect(html.match(/type="password"/g)).toHaveLength(3);
    expect(html).toContain('aria-label="Show password"');
    expect(html).toContain("At least 12 characters");
    expect(html.match(/autoComplete="new-password"/g)).toHaveLength(2);
  });
});

describe("the required change", () => {
  it("explains why and offers signing out", () => {
    const html = render(<PasswordChangeRequired />);
    expect(html).toContain("Choose your own password");
    expect(html).toContain("Your school chose a password for you");
    expect(html).toContain("Current password");
    expect(html).toContain("Save and continue");
    expect(html).toContain("Sign out");
  });
});
