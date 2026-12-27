import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { messages } from "@school/i18n";
import { pk } from "@/lib/points/queries";
import { StaffBadgesCard } from "./staff-badges-card";

vi.mock("@/components/calendar-preference", () => ({ useFormatInstant: () => (instant: string) => `at ${instant}` }));
vi.mock("@/i18n/navigation", () => ({ Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => <a href={href} {...rest}>{children}</a> }));
vi.mock("./home-award-sheet", () => ({ HomeAwardButton: () => null }));

const badge = { badgeId: "b1", code: "READ", name: "Reading Champion", awardedAt: "2026-12-12T09:00:00Z" };

function render(points: object | null) {
  const client = new QueryClient({ defaultOptions: { queries: { enabled: false } } });
  if (points) client.setQueryData(pk.student("s1", "st1"), { studentId: "st1", displayName: "Abel Tadesse", school: { total: 3, categories: [] }, ...points });
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <StaffBadgesCard schoolId="s1" studentId="st1" />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the staff student page's badges", () => {
  it("shows each earned badge with its certificate link when the API says the caller may print, ids only in the address", () => {
    const html = render({ certificatesAvailable: true, badges: [badge] });
    expect(html).toContain("Reading Champion");
    expect(html).toContain('data-testid="badge-certificate"');
    expect(html).toContain('href="/certificates/s1/st1/b1"');
  });

  it("shows the badges without a link when the API does not allow printing (feature or badges off)", () => {
    const html = render({ certificatesAvailable: false, badges: [badge] });
    expect(html).toContain("Reading Champion");
    expect(html).not.toContain("badge-certificate");
  });

  it("shows nothing when the student has no badge, or when the points could not be read", () => {
    expect(render({ certificatesAvailable: true, badges: [] })).toBe("");
    expect(render(null)).toBe("");
  });
});
