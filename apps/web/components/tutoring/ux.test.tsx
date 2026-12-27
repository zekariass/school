import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities, DirectoryCard, DirectoryProfile } from "@/lib/tutor-directory/types";
import { BIO_PREVIEW_CHARS } from "@/lib/tutor-directory/profile-rules";
import type { ProfileService } from "@/lib/tutoring/types";
import { tk } from "@/lib/tutors/queries";
import { DirectoryTutor } from "../tutor-directory/directory-tutor";
import { OrderingNote } from "../tutor-directory/ordering-note";
import { ProfileView } from "../tutor-directory/profile-view";
import { SearchChips } from "../tutor-directory/search-chips";
import { TutorCard } from "../tutor-directory/tutor-card";
import { ActiveFilterChips } from "./active-filter-chips";
import { ACTION_PANEL_ID, PanelActionBar, scrollBehaviorFor } from "./panel-action-bar";

vi.mock("@/components/calendar-preference", () => ({ useFormatDate: () => (date: string) => date, useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"] }) }));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/tutor-directory",
  useRouter: () => ({ push: () => undefined, back: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ mediaId, alt, variant, fallback }: { mediaId?: string; alt: string; variant: string; fallback?: React.ReactNode }) =>
    mediaId ? <span data-media={mediaId} data-variant={variant} role="img" aria-label={alt} /> : <>{fallback}</>,
}));

const en = messages.en;
const esc = (text: string) => text.replace(/'/g, "&#x27;");
const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const SERVICE = "6b2e1d63-2222-4333-8444-555566667777";
const HOME_SERVICE = "7c3f2e74-3333-4444-8555-666677778888";
const ID = "8d40f385-4444-4555-8666-777788889999";

const caps: DirectoryCapabilities = { enabled: true, mayUse: true, countryCode: "KE", maxPageSize: 20, ordering: { factors: ["RELEVANCE"], paidPlacement: false } };

const online = (over: Partial<ProfileService> = {}): ProfileService => ({
  id: SERVICE,
  teachingType: "INDIVIDUAL",
  deliveryMode: "ONLINE",
  mediaFormat: "VIDEO",
  prices: [
    { durationMinutes: 60, priceMinor: 250000, currencyCode: "KES" },
    { durationMinutes: 30, priceMinor: 140000, currencyCode: "KES" },
  ],
  canBook: true,
  ...over,
});
const home = (over: Partial<ProfileService> = {}): ProfileService => ({ id: HOME_SERVICE, teachingType: "INDIVIDUAL", deliveryMode: "HOME", canBook: true, prices: [], ...over });

const profile = (over: Partial<DirectoryProfile> = {}): DirectoryProfile => ({
  tutorId: TUTOR,
  displayName: "Amina W.",
  verified: true,
  subjects: [{ name: "Maths" }],
  settings: { teachesOnline: true, teachesInPerson: false, acceptingLearners: true },
  availability: [{ id: "s", dayOfWeek: 1, startTime: "09:00:00", endTime: "11:00:00", timeZone: "Africa/Nairobi", active: true }],
  services: [],
  ...over,
});

function render(node: React.ReactNode, seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(metaQuery.queryKey, {
    apiVersion: "v1",
    emailDeliveryAvailable: true,
    buildVersion: "t",
    defaultCountry: "KE",
    serverTime: "2026-12-10T00:00:00Z",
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
  ).replace(/\u00a0/g, " ");
}

const profilePage = (p: DirectoryProfile) =>
  render(<DirectoryTutor tutorId={TUTOR} today="2026-12-10" />, (client) => {
    client.setQueryData(dk.capabilities, caps);
    client.setQueryData(dk.profile(TUTOR), p);
  });

describe("the bar at the foot of a phone screen", () => {
  it("is below lg only, never printed, padded by the safe area, with the price and one button", () => {
    const html = render(<PanelActionBar label="Book a lesson" detail="From KES 1,400.00" />);
    expect(html).toContain("lg:hidden");
    expect(html).toContain("print:hidden");
    expect(html).toContain("env(safe-area-inset-bottom)");
    expect(html).toContain("From KES 1,400.00");
    expect(html.match(/<button/g)).toHaveLength(1);
    expect(html).toContain("Book a lesson");
  });

  it("draws a bare button without a price when the API gave none", () => {
    expect(render(<PanelActionBar label="Choose" detail={null} />)).not.toContain("<p");
  });

  it("scrolls smoothly only for somebody who did not ask for less motion", () => {
    expect(scrollBehaviorFor(false)).toBe("smooth");
    expect(scrollBehaviorFor(true)).toBe("auto");
  });
});

describe("the tutor's profile on a phone", () => {
  const bookable = profile({ services: [online()] });

  it("has the bar with the lowest price and the panel it leads to (an id, focusable)", () => {
    const html = profilePage(bookable);
    expect(html).toContain('data-testid="panel-action-bar"');
    const bar = html.slice(html.indexOf('data-testid="panel-action-bar"') - 400);
    expect(bar).toContain(en.tutoring.panel.title);
    expect(bar).toContain("From KES 1,400.00 · 30 min");
    expect(html).toContain(`<aside id="${ACTION_PANEL_ID}" tabindex="-1"`);
  });

  it("leads a tutor who teaches only at a home to the request panel, with no price", () => {
    const html = profilePage(profile({ services: [home()] }));
    const start = html.indexOf('data-testid="panel-action-bar"');
    expect(start).toBeGreaterThan(0);
    const bar = html.slice(html.lastIndexOf("<div", start), html.indexOf("</div>", start));
    expect(bar).toContain(esc(en.home.panel.request));
    expect(bar).not.toContain("KES");
  });

  it("has no bar for a tutor with no panel, and no padding for it", () => {
    const html = profilePage(profile());
    expect(html).not.toContain('data-testid="panel-action-bar"');
    expect(html).not.toContain("safe-area-inset-bottom");
  });

  it("hides the usual weekly times while a booking panel shows slots in the viewer's zone, and keeps them without one", () => {
    expect(profilePage(bookable)).not.toContain(esc(en.tutorDirectory.profile.availability));
    expect(profilePage(profile())).toContain(esc(en.tutorDirectory.profile.availability));
    // The tutor's own preview has no panel: it shows them.
    expect(render(<ProfileView profile={bookable} heading="h3" />)).toContain(esc(en.tutorDirectory.profile.availability));
  });
});

describe("the bio", () => {
  const long = "x".repeat(BIO_PREVIEW_CHARS + 1);

  it("folds a long bio to a few lines behind a Read more button that says whether it is open", () => {
    const html = render(<ProfileView profile={profile({ bio: long })} />);
    expect(html).toContain("line-clamp-6");
    expect(html).toContain('data-testid="profile-bio-toggle"');
    expect(html).toContain('aria-expanded="false"');
    expect(html).toContain(en.tutorDirectory.profile.readMore);
  });

  it("shows a short bio whole, with no button", () => {
    const html = render(<ProfileView profile={profile({ bio: "I teach maths." })} />);
    expect(html).not.toContain("line-clamp-6");
    expect(html).not.toContain('data-testid="profile-bio-toggle"');
  });
});

describe("the rest of the profile's tidy-up", () => {
  it("makes the rating a button that leads to the reviews, only where the page gives a way", () => {
    const rated = profile({ rating: { average: 4.5, count: 12 } });
    const withLink = render(<ProfileView profile={rated} onOpenReviews={() => undefined} />);
    expect(withLink).toContain('data-testid="rating-open-reviews"');
    expect(withLink).toContain(en.reviews.summary.readReviews);
    expect(render(<ProfileView profile={rated} />)).not.toContain('data-testid="rating-open-reviews"');
    // No rating from the API: nothing, never a zero.
    expect(render(<ProfileView profile={profile()} onOpenReviews={() => undefined} />)).not.toContain('data-testid="rating"');
  });

  it("leaves out 'No places listed' for a tutor who teaches neither in person nor at a home", () => {
    const html = render(<ProfileView profile={profile({ locations: [] })} />);
    expect(html).not.toContain(esc(en.tutorDirectory.profile.noPlaces));
    expect(html).not.toContain(esc(en.tutorDirectory.profile.places));
    const inPerson = render(<ProfileView profile={profile({ locations: [], settings: { teachesInPerson: true } })} />);
    expect(inPerson).toContain(esc(en.tutorDirectory.profile.noPlaces));
  });

  it("names the sections for what they hold", () => {
    const html = render(<ProfileView profile={profile()} />);
    expect(html).toContain(en.tutorDirectory.profile.lessons);
    expect(en.tutorDirectory.profile.lessons).not.toBe("Who they teach");
    expect(en.tutorDirectory.profile.delivery).toBe("Lesson type");
  });
});

describe("a result card", () => {
  const card: DirectoryCard = { tutorId: TUTOR, displayName: "Amina W.", verified: true, relevance: 0, activeWeek: "2026-11-30" };

  it("names the tutor with an h2 on its own and an h3 under a results heading", () => {
    expect(render(<TutorCard card={card} />)).toMatch(/<h2[^>]*>.*Amina W\./);
    const nested = render(<TutorCard card={card} headingLevel="h3" />);
    expect(nested).toMatch(/<h3[^>]*>.*Amina W\./);
    expect(nested).not.toContain("<h2");
  });

  it("does not show when the listing last changed", () => {
    const html = render(<TutorCard card={card} />);
    expect(html).not.toContain("2026-11-30");
    expect(html).not.toMatch(/last changed/i);
  });
});

describe("the ordering note", () => {
  it("is one compact line: the factors inline, then that nobody can pay for placement", () => {
    const html = render(<OrderingNote ordering={{ factors: ["RELEVANCE", "DAILY_ROTATION"], paidPlacement: false }} />);
    expect(html).not.toContain("<p");
    expect(html.match(/<li/g)).toHaveLength(2);
    expect(html).toContain(esc(en.tutorDirectory.ordering.factor.RELEVANCE));
    expect(html).toContain(en.tutorDirectory.ordering.noPaidPlacement);
  });

  it("draws nothing without factors and does not claim 'no paid placement' unless the API says so", () => {
    expect(render(<OrderingNote ordering={{ factors: [] }} />)).toBe("");
    expect(render(<OrderingNote ordering={{ factors: ["RELEVANCE"] }} />)).not.toContain(en.tutorDirectory.ordering.noPaidPlacement);
  });
});

describe("the removable chips above the results", () => {
  it("draw nothing without a chip, and a labelled remove button for each", () => {
    expect(render(<ActiveFilterChips chips={[]} />)).toBe("");
    const html = render(<ActiveFilterChips chips={[{ key: "a", label: "Maths", onRemove: () => undefined }]} />);
    expect(html).toContain(`aria-label="${en.tutoring.filterChips.active}"`);
    expect(html).toContain(esc(en.tutoring.filterChips.remove.replace("{name}", "Maths")));
    expect(html).toContain("size-11");
  });

  it("are the filters of the search that was sent, named in the person's words", () => {
    const html = render(
      <SearchChips params={{ q: "algebra", subjectId: ID, deliveryMode: "HOME", areaId: ID, minPrice: 100000, maxPrice: 300000, currencyCode: "KES", day: 1, timeFrom: "09:00", timeTo: "11:00", acceptingOnly: true }} areaName="North Ward" onRemove={() => undefined} />,
      (client) => client.setQueryData(dk.curriculum, { subjects: [{ id: ID, versionId: "v", name: { en: "Mathematics" } }], levels: [] }),
    );
    expect(html).toContain("“algebra”");
    expect(html).toContain("Mathematics");
    expect(html).toContain(en.tutorDirectory.filters.deliveryOption.HOME);
    expect(html).toContain("North Ward");
    expect(html).toContain("1,000.00 to KES 3,000.00");
    expect(html).toContain("Monday");
    expect(html).toContain("09:00 to 11:00");
    expect(html).toContain(esc(en.tutorDirectory.filters.acceptingOnly));
  });

  it("leave out a chip that has no words rather than draw it empty", () => {
    const html = render(<SearchChips params={{ subjectId: ID }} areaName="" onRemove={() => undefined} />);
    expect(html).toBe("");
  });
});
