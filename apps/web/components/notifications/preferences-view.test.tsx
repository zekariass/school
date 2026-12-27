import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { notificationKeys } from "@/lib/notifications/keys";
import type { PreferencesView as Prefs } from "@/lib/notifications/types";
import { PreferencesView } from "./preferences-view";

// the announcement channel card has its own tests and its own data
vi.mock("@/components/announcements/channel-prefs-card", () => ({ ChannelPrefsCard: () => null }));

const prefs: Prefs = {
  categories: [
    {
      code: "CLASSROOM",
      label: "Classroom",
      types: [
        {
          code: "NEW_POST",
          label: "Class posts",
          canBeUrgent: false,
          userCanDisable: true,
          urgentOverridesPreferences: false,
          channels: [
            { channel: "IN_APP", enabled: true, locked: true },
            { channel: "PUSH", enabled: true, locked: false },
            { channel: "EMAIL", enabled: false, locked: false },
          ],
        },
      ],
    },
    {
      code: "ACCOUNT",
      label: "Account",
      types: [
        {
          code: "SIGN_IN_CHANGED",
          label: "Sign-in changes",
          canBeUrgent: false,
          userCanDisable: false,
          urgentOverridesPreferences: false,
          channels: [
            { channel: "IN_APP", enabled: true, locked: true },
            { channel: "PUSH", enabled: true, locked: true },
            { channel: "EMAIL", enabled: true, locked: true },
          ],
        },
      ],
    },
    {
      code: "SCHOOL",
      label: "School",
      types: [
        {
          code: "ANNOUNCEMENT_PUBLISHED",
          label: "Announcements",
          canBeUrgent: true,
          userCanDisable: true,
          urgentOverridesPreferences: true,
          // announcements have their own e-mail channel: the API offers no EMAIL here
          channels: [
            { channel: "IN_APP", enabled: true, locked: true },
            { channel: "PUSH", enabled: true, locked: false },
          ],
        },
      ],
    },
  ],
};

function render() {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(notificationKeys.preferences, prefs);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <PreferencesView />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

function rowOf(html: string, code: string): string {
  const items = html.split("<li ").slice(1);
  const row = items.find((item) => item.includes(code === "NEW_POST" ? "Class posts" : code === "SIGN_IN_CHANGED" ? "Sign-in changes" : "Announcements"));
  if (!row) throw new Error(`no row for ${code}`);
  return row.split("</li>")[0] ?? row;
}

describe("notification settings: e-mail", () => {
  it("offers an e-mail switch next to push for a type that offers it, off until chosen", () => {
    const row = rowOf(render(), "NEW_POST");
    expect(row).toContain("Push");
    expect(row).toContain("E-mail");
    expect(row).not.toContain("email-lock-");
    // two switches: push on, e-mail off
    expect(row.match(/role="switch"/g)).toHaveLength(2);
    expect(row.match(/aria-checked="true"/g)).toHaveLength(1);
    expect(row.match(/aria-checked="false"/g)).toHaveLength(1);
  });

  it("shows the account-security notice as always sent by e-mail and cannot be switched off", () => {
    const html = render();
    const row = rowOf(html, "SIGN_IN_CHANGED");
    expect(row).toContain('data-testid="email-lock-SIGN_IN_CHANGED"');
    expect(row).toContain("Security notices are always sent by e-mail to your verified address.");
    expect(row.match(/disabled=""/g)?.length).toBeGreaterThanOrEqual(2);
  });

  it("shows no e-mail switch for a type the API does not offer it for", () => {
    const row = rowOf(render(), "ANNOUNCEMENT_PUBLISHED");
    expect(row).toContain("Push");
    expect(row).not.toContain("E-mail");
    expect(row.match(/role="switch"/g)).toHaveLength(1);
  });

  it("explains that e-mail is off until switched on", () => {
    expect(render()).toContain("E-mail is off until you switch it on");
  });
});
