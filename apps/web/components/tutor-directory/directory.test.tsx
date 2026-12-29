import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities, DirectoryCard, DirectoryProfile, DirectorySearchResult } from "@/lib/tutor-directory/types";
import { tk } from "@/lib/tutors/queries";
import { DirectorySearch } from "./directory-search";
import { DirectoryTutor } from "./directory-tutor";
import { DirectoryEntryCard } from "./entry-card";
import { ProfileView } from "./profile-view";

vi.mock("@/components/calendar-preference", () => ({ useFormatDate: () => (date: string) => date, useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"] }) }));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/tutor-directory",
  // The booking panel of the profile goes to the confirm page with it (M46).
  useRouter: () => ({ push: () => undefined, back: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ mediaId, alt, variant, fallback }: { mediaId?: string; alt: string; variant: string; fallback?: React.ReactNode }) =>
    mediaId ? <span data-media={mediaId} data-variant={variant} role="img" aria-label={alt} /> : <>{fallback}</>,
}));

const en = messages.en.tutorDirectory;
const esc = (text: string) => text.replace(/'/g, "&#x27;");
const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const PHOTO = "7b2e1d63-2222-4333-8444-555566667777";

const caps = (over: Partial<DirectoryCapabilities> = {}): DirectoryCapabilities => ({
  enabled: true,
  mayUse: true,
  countryCode: "KE",
  maxPageSize: 20,
  ordering: { factors: ["RELEVANCE", "RECENT_ACTIVITY", "DAILY_ROTATION"], paidPlacement: false },
  ...over,
});
const card: DirectoryCard = {
  tutorId: TUTOR,
  displayName: "Amina W.",
  photoMediaId: PHOTO,
  verified: true,
  headline: "Maths for teenagers",
  yearsExperience: 1,
  subjects: ["Maths"],
  languages: ["sw"],
  areas: [{ id: "a", level: 1, name: { en: "North Ward" } }],
  teachesOnline: true,
  teachesInPerson: false,
  rate: { fromMinor: 25000, unit: "HOUR", currencyCode: "KES" },
  acceptingLearners: true,
  relevance: 0,
  activeWeek: "2026-11-30",
};
const profile: DirectoryProfile = {
  tutorId: TUTOR,
  displayName: "Amina W.",
  verified: true,
  headline: "Maths for teenagers",
  bio: "Call me <b>now</b> https://example.test",
  subjects: [{ name: "Maths", curriculumSubject: { id: "c", name: { en: "Mathematics" } }, levelFrom: { id: "l1", name: { en: "Grade 7" } }, levelTo: { id: "l2", name: { en: "Grade 9" } } }],
  languages: [{ languageCode: "sw", proficiency: "NATIVE" }],
  locations: [{ id: "p", area: { id: "a", name: { en: "North Ward" } }, parents: [{ id: "c", name: { en: "Capital" } }], neighbourhood: "Old market", primary: true }],
  settings: { teachesOnline: false, teachesInPerson: true, serviceRadiusKm: 5, ageGroups: ["PRIMARY"], acceptingLearners: false },
  availability: [{ id: "s", dayOfWeek: 1, startTime: "09:00:00", endTime: "11:00:00", timeZone: "Africa/Nairobi", active: true }],
};

function render(node: React.ReactNode, seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(metaQuery.queryKey, {
    apiVersion: "v1",
    emailDeliveryAvailable: true,
    buildVersion: "t",
    defaultCountry: "KE",
    serverTime: "2026-12-03T00:00:00Z",
    service: "api",
    supportedLocales: ["en"],
    countries: [{ code: "KE", name: "Kenya", phoneCountryCode: "+254", defaultTimezone: "Africa/Nairobi", defaultLanguageCode: "sw", defaultCalendarCode: "GREGORIAN", currencyCode: "KES", languageCodes: ["sw"], calendarCodes: ["GREGORIAN"] }],
  });
  client.setQueryData(tk.languages, []);
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const seedSearch = (c: DirectoryCapabilities, result?: DirectorySearchResult) => (client: QueryClient) => {
  client.setQueryData(dk.capabilities, c);
  if (result) client.setQueryData(dk.search({}), { pages: [result], pageParams: [undefined] });
};

describe("the search page follows the capabilities", () => {
  it("draws nothing of the directory while it is off, not even its title", () => {
    const html = render(<DirectorySearch />, seedSearch(caps({ enabled: false })));
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain(en.title);
  });

  it("draws nothing of it before the API answered", () => {
    expect(render(<DirectorySearch />)).not.toContain(en.title);
  });

  it("tells an adult the API does not accept, without a search form or results", () => {
    const html = render(<DirectorySearch />, seedSearch(caps({ mayUse: false, reason: "NOT_VERIFIED_ADULT" }), { items: [card] }));
    expect(html).toContain(esc(en.notVerified));
    expect(html).not.toContain('role="search"');
    expect(html).not.toContain("Amina W.");
  });

  it("shows the results, their link by id and how they are ordered", () => {
    const html = render(<DirectorySearch />, seedSearch(caps(), { items: [card], ordering: caps().ordering! }));
    expect(html).toContain('role="search"');
    expect(html).toContain(`href="/tutor-directory/${TUTOR}"`);
    expect(html).toContain('data-testid="tutor-rows"');
    expect(html).toContain('data-testid="directory-hero"');
    expect(html).toMatch(/<h1[^>]*>Find the right tutor for your child<\/h1>/);
    expect(html).toContain('data-variant="THUMB"');
    expect(html).toContain("KES");
    // The listing's last change is for the order, not for the card.
    expect(html).not.toContain("2026-11-30");
    // The tutor's name is an h3 under the results' h2, and the results heading is a landing point for focus.
    expect(html).toMatch(/<h3[^>]*>.*Amina W\./);
    expect(html).toMatch(/<h2[^>]*tabindex="-1"[^>]*>/);
    expect(html).toContain('data-testid="directory-results-status"');
    expect(html).toContain('data-testid="filter-footer"');
    expect(html).toContain(en.ordering.factor.RELEVANCE.replace(/'/g, "&#x27;"));
    expect(html).toContain(en.ordering.noPaidPlacement);
    // No contact, message or booking action on a result.
    expect(html).not.toMatch(/mailto:|tel:|href="\/messages/);
  });

  it("says when nothing matches", () => {
    expect(render(<DirectorySearch />, seedSearch(caps(), { items: [] }))).toContain(en.empty);
  });

  it("puts no name on a search field, so nothing can be submitted into the address", () => {
    const html = render(<DirectorySearch />, seedSearch(caps(), { items: [] }));
    const form = html.slice(html.indexOf("<form"), html.indexOf("</form>"));
    expect(form).not.toMatch(/ name="/);
    expect(form).not.toMatch(/ action="/);
  });
});

describe("one tutor", () => {
  const seed = (c: DirectoryCapabilities) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, c);
    client.setQueryData(dk.profile(TUTOR), profile);
  };

  it("shows the public profile as plain text with places, levels and times", () => {
    const html = render(<DirectoryTutor tutorId={TUTOR} />, seed(caps()));
    expect(html).toContain("Amina W.");
    // The tutor's text is text: no markup, no link.
    expect(html).toContain("&lt;b&gt;now&lt;/b&gt;");
    expect(html).not.toContain('href="https://example.test');
    // Subjects sit under each level they are taught at (the two ends while the curriculum's levels are not known).
    expect(html).toContain("Maths");
    expect(html).toContain("Grade 7");
    expect(html).toContain("Grade 9");
    expect(html).toContain("Old market, North Ward, Capital");
    expect(html).toContain("Monday");
    expect(html).toContain("09:00 – 11:00");
    expect(html).toContain("Africa/Nairobi");
    expect(html).toContain(en.rate.notGiven);
    expect(html).toContain(en.accepting.no);
    expect(html).not.toMatch(/mailto:|tel:|href="\/messages/);
  });

  it("is nothing for somebody the API does not let in", () => {
    const html = render(<DirectoryTutor tutorId={TUTOR} />, seed(caps({ enabled: false })));
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain("Amina W.");
  });

  it("nests its headings under the page that shows it", () => {
    expect(render(<ProfileView profile={profile} />)).toMatch(/<h1[^>]*>Amina W\./);
    const nested = render(<ProfileView profile={profile} heading="h3" />);
    expect(nested).toMatch(/<h3[^>]*>Amina W\./);
    expect(nested).not.toMatch(/<h1|<h2/);
  });
});

describe("the entry on the account page", () => {
  const entry = (c?: DirectoryCapabilities) => render(<DirectoryEntryCard />, (client) => c && client.setQueryData(dk.capabilities, c));

  it("shows only when the API says the person may use the directory", () => {
    expect(entry(caps())).toContain('href="/tutor-directory"');
    expect(entry(caps({ mayUse: false }))).toBe("");
    expect(entry(caps({ enabled: false }))).toBe("");
    expect(entry(undefined)).toBe("");
  });
});
