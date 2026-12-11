import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities, DirectoryCard, DirectoryProfile } from "@/lib/tutor-directory/types";
import { tgk } from "@/lib/tutoring/queries";
import type { BookableSlots, Learner, ProfileService } from "@/lib/tutoring/types";
import { weekWindow } from "@/lib/tutoring/week";
import { tik } from "@/lib/tutor-inquiries/keys";
import { tk } from "@/lib/tutors/queries";
import { TutorCard } from "../tutor-directory/tutor-card";
import { DirectoryTutor } from "../tutor-directory/directory-tutor";
import { SearchFilters } from "../tutor-directory/search-filters";
import { BookingPanel } from "./booking-panel";
import { GroupClassCard } from "./group-class-card";
import { GroupClassesView } from "./group-classes-view";
import { LearnerDialog } from "./learner-dialog";
import { LearnersView } from "./learners-view";
import { SavedView } from "./saved-view";
import { SaveTutorButton } from "./save-button";
import { TutoringTabs, activeTab } from "./tutoring-tabs";

let pathname = "/tutoring/saved";
vi.mock("@/components/calendar-preference", () => ({ useFormatDate: () => (date: string) => date, useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"] }) }));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => pathname,
  useRouter: () => ({ push: () => undefined, back: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ mediaId, alt, variant, fallback }: { mediaId?: string; alt: string; variant: string; fallback?: React.ReactNode }) =>
    mediaId ? <span data-media={mediaId} data-variant={variant} role="img" aria-label={alt} /> : <>{fallback}</>,
}));
// A dialog's content is drawn in a portal that a static render does not reach: its form is drawn in place.
vi.mock("@/components/school/form-dialog", () => ({
  FormDialog: ({ title, error, children }: { title: string; error?: string | null; children: React.ReactNode }) => (
    <form aria-label={title} data-testid="dialog">
      {children}
      {error ? <p role="alert">{error}</p> : null}
    </form>
  ),
}));

const en = messages.en;
const esc = (text: string) => text.replace(/'/g, "&#x27;");
const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const SERVICE = "6b2e1d63-2222-4333-8444-555566667777";
const OTHER = "7c3f2e74-3333-4444-8555-666677778888";
const PHOTO = "8d40f385-4444-4555-8666-777788889999";
const ZONE = "Africa/Nairobi";
const TODAY = "2026-12-10";

const caps = (over: Partial<DirectoryCapabilities> = {}): DirectoryCapabilities => ({ enabled: true, mayUse: true, countryCode: "KE", maxPageSize: 20, lessonDurations: [30, 45, 60, 90], ordering: { factors: ["RELEVANCE"], paidPlacement: false }, ...over });

const card: DirectoryCard = {
  tutorId: TUTOR,
  displayName: "Amina W.",
  photoMediaId: PHOTO,
  verified: true,
  headline: "Maths for teenagers",
  yearsExperience: 6,
  subjects: ["Maths", "Physics"],
  languages: ["sw"],
  areas: [{ id: "a", level: 1, name: { en: "North Ward" } }],
  teachesOnline: true,
  teachesInPerson: true,
  acceptingLearners: true,
  relevance: 0,
  activeWeek: "2026-11-30",
  services: [
    { teachingType: "INDIVIDUAL", deliveryMode: "ONLINE", mediaFormat: "VIDEO" },
    { teachingType: "INDIVIDUAL", deliveryMode: "HOME" },
  ],
  startingPrice: { durationMinutes: 45, priceMinor: 120000, currencyCode: "KES" },
  saved: false,
  availableDays: [1, 3, 5],
  subjectLevels: [
    { name: "Maths", levelFrom: { id: "g7", sequence: 7, name: { en: "Grade 7" } }, levelTo: { id: "g9", sequence: 9, name: { en: "Grade 9" } } },
    { name: "Physics", levelFrom: { id: "g9", sequence: 9, name: { en: "Grade 9" } } },
  ],
};

const service = (over: Partial<ProfileService> = {}): ProfileService => ({
  id: SERVICE,
  teachingType: "INDIVIDUAL",
  deliveryMode: "ONLINE",
  mediaFormat: "VIDEO",
  description: "Calm, step by step",
  subjects: ["Maths"],
  prices: [
    { durationMinutes: 60, priceMinor: 250000, currencyCode: "KES" },
    { durationMinutes: 30, priceMinor: 140000, currencyCode: "KES" },
  ],
  minNoticeHours: 12,
  bookingHorizonDays: 30,
  canBook: true,
  ...over,
});

function render(node: React.ReactNode, seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(metaQuery.queryKey, {
    apiVersion: "v1",
    buildVersion: "t",
    defaultCountry: "KE",
    serverTime: "2026-12-10T00:00:00Z",
    service: "api",
    supportedLocales: ["en"],
    countries: [{ code: "KE", name: "Kenya", phoneCountryCode: "+254", defaultTimezone: ZONE, defaultLanguageCode: "sw", defaultCalendarCode: "GREGORIAN", currencyCode: "KES", languageCodes: ["sw"], calendarCodes: ["GREGORIAN"] }],
  });
  client.setQueryData(tk.languages, []);
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("a tutor card", () => {
  const html = render(<TutorCard card={card} />);

  it("shows the photo as a THUMB, the name linked by id, and the VERIFIED badge only when the API says so", () => {
    expect(html).toContain('data-variant="THUMB"');
    expect(html).toContain(`href="/tutor-directory/${TUTOR}"`);
    expect(html).toContain("Amina W.");
    expect(html).toContain(en.tutorDirectory.verified);
    expect(render(<TutorCard card={{ ...card, verified: false }} />)).not.toContain(en.tutorDirectory.verified);
  });

  it("names each kind of lesson offered with an icon, and the starting price with its length", () => {
    expect(html).toContain('data-kind="ONLINE_VIDEO"');
    expect(html).toContain('data-kind="HOME"');
    expect(html).not.toContain('data-kind="ONLINE_AUDIO"');
    expect(html).toContain("From");
    expect(html).toContain("1,200.00");
    expect(html).toContain("45 min");
  });

  it("shows years of experience, subjects and the buttons: Choose tutor, a heart, and no rating", () => {
    expect(html).toContain("Years of experience: 6");
    // Grades per subject and the days the tutor has windows on come from the card itself.
    expect(html).toContain("Maths, Grade 7 to Grade 9 · Physics, Grade 9");
    expect(html).toContain("Available on Monday, Wednesday, Friday");
    expect(html).toContain(en.tutorDirectory.card.choose);
    expect(html).toContain('data-testid="save-tutor"');
    expect(html.toLowerCase()).not.toMatch(/rating|stars?\b/);
  });

  it("says a tutor is available every day, and falls back to the plain subject names without levels", () => {
    const html = render(<TutorCard card={{ ...card, availableDays: [1, 2, 3, 4, 5, 6, 7], subjectLevels: [] }} />);
    expect(html).toContain(en.tutorDirectory.card.availableEveryDay);
    expect(html).toContain("Maths · Physics");
  });

  it("falls back to the tutor's stated way of teaching and rate while they have no services", () => {
    const old = render(<TutorCard card={{ ...card, services: [], startingPrice: undefined, rate: { fromMinor: 25000, unit: "HOUR", currencyCode: "KES" } }} />);
    expect(old).toContain(en.tutorDirectory.mode.IN_PERSON);
    expect(old).toContain("per hour");
  });

  it("offers no contact detail or way around the platform", () => {
    expect(html).not.toMatch(/mailto:|tel:|href="\/messages/);
  });
});

describe("the heart", () => {
  it("shows the saved flag of the card, and asks the API for nothing to know it", () => {
    let cache: QueryClient | undefined;
    expect(render(<SaveTutorButton tutorId={TUTOR} name="Amina W." saved={false} />, (c) => (cache = c))).toContain('aria-pressed="false"');
    expect(render(<SaveTutorButton tutorId={TUTOR} name="Amina W." saved={undefined} />)).toContain('aria-pressed="false"');
    const saved = render(<SaveTutorButton tutorId={TUTOR} name="Amina W." saved />);
    expect(saved).toContain('aria-pressed="true"');
    expect(saved).toContain(esc("Remove Amina W. from saved"));
    expect((cache?.getQueryCache().getAll() ?? []).filter((q) => JSON.stringify(q.queryKey).includes("saved"))).toEqual([]);
  });

  it("is pressed on the card and on the labelled profile button when the API says saved", () => {
    expect(render(<TutorCard card={{ ...card, saved: true }} />)).toContain('aria-pressed="true"');
    expect(render(<SaveTutorButton tutorId={TUTOR} name="Amina W." saved labelled />)).toContain(en.tutoring.save.saved);
  });
});

describe("the filters column", () => {
  const html = render(<SearchFilters currency="KES" durations={[30, 45, 60, 90]} onSearch={() => undefined} />, (client) =>
    client.setQueryData(dk.curriculum, {
      subjects: [{ id: "cs", versionId: "v1", name: { en: "Mathematics" } }],
      levels: [{ id: "g7", versionId: "v1", sequence: 7, name: { en: "Grade 7" } }],
    }),
  );

  it("offers the filters of the discovery design: level, subject, delivery, classroom, kind, length, price, day and time", () => {
    const f = en.tutorDirectory.filters;
    for (const label of [f.level, f.delivery, f.media, f.teaching, f.length, f.when, f.day, f.timeFrom, f.timeTo]) expect(html).toContain(esc(label));
    expect(html).toContain(esc(f.price.replace("{currency}", "KES")));
    expect(html).toContain(f.deliveryOption.ONLINE);
    expect(html).toContain(f.deliveryOption.HOME);
    expect(html).toContain("60 min");
  });

  it("is a search form with no field name and no action, so nothing can reach the address", () => {
    expect(html).toContain('role="search"');
    const form = html.slice(html.indexOf("<form"), html.indexOf("</form>"));
    expect(form).not.toMatch(/ name="/);
    expect(form).not.toMatch(/ action="/);
  });

  it("offers no price fields while the currency is unknown", () => {
    expect(render(<SearchFilters currency={undefined} durations={[30]} onSearch={() => undefined} />)).not.toContain(en.tutorDirectory.filters.minPrice);
  });

  it("offers the lesson lengths the API names, and none while it names none", () => {
    expect(html).toContain("45 min");
    const none = render(<SearchFilters currency="KES" durations={[]} onSearch={() => undefined} />);
    expect(none).not.toContain(esc(en.tutorDirectory.filters.length));
    expect(render(<SearchFilters currency="KES" durations={[20, 75]} onSearch={() => undefined} />)).toContain("75 min");
  });

  it("uses pressed buttons, not radio inputs, for the short choices", () => {
    expect(html).toContain('aria-pressed="false"');
    expect(html).not.toContain('type="radio"');
  });
});

describe("the booking panel", () => {
  const panelProps = { tutorId: TUTOR, subjects: ["Maths"], acceptingLearners: true, viewerZone: ZONE, today: TODAY };
  const window = weekWindow(TODAY, ZONE);
  const slotsFor = (slots: BookableSlots["slots"]): BookableSlots => ({ tutorId: TUTOR, serviceId: SERVICE, durationMinutes: 60, timeZone: "Europe/London", slots });
  const seedSlots = (data: BookableSlots) => (client: QueryClient) => client.setQueryData(tgk.slots(TUTOR, SERVICE, 60, window.from), data);

  it("shows the week, the times in the viewer's zone with the zone named, and the tutor's zone when it differs", () => {
    const html = render(
      <BookingPanel {...panelProps} services={[service()]} />,
      seedSlots(slotsFor([{ startsAt: "2026-12-10T12:00:00Z", endsAt: "2026-12-10T13:00:00Z" }, { startsAt: "2026-12-10T16:30:00Z", endsAt: "2026-12-10T17:30:00Z" }])),
    );
    expect(html).toContain('data-testid="week-strip"');
    expect(html).toContain('data-testid="booking-slots"');
    // 12:00 UTC is 15:00 in Nairobi.
    expect(html).toContain("03:00 PM");
    expect(html).toContain("07:30 PM");
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html).toMatch(/Europe\/London \(GMT(\+0)?\)/);
    expect(html).toMatch(/Thursday,? (10 December|December 10)/);
  });

  it("does not mention the tutor's zone when it is the viewer's", () => {
    const html = render(<BookingPanel {...panelProps} services={[service()]} />, seedSlots({ ...slotsFor([{ startsAt: "2026-12-10T12:00:00Z", endsAt: "2026-12-10T13:00:00Z" }]), timeZone: ZONE }));
    expect(html).not.toContain(en.tutoring.panel.tutorZone.replace("{zone}", "").trim());
  });

  it("says so when no time is free this week, and shows no time button", () => {
    const html = render(<BookingPanel {...panelProps} services={[service()]} />, seedSlots(slotsFor([])));
    expect(html).toContain('data-testid="booking-no-slots"');
    expect(html).not.toContain('data-testid="booking-slots"');
  });

  it("keeps Continue off while no booking step is wired, with its reason", () => {
    const html = render(<BookingPanel {...panelProps} services={[service()]} />, seedSlots(slotsFor([{ startsAt: "2026-12-10T12:00:00Z", endsAt: "2026-12-10T13:00:00Z" }])));
    expect(html).toMatch(/data-testid="booking-continue"[^>]*disabled|disabled=""[^>]*data-testid="booking-continue"/);
    expect(html).toContain(esc(en.tutoring.panel.bookingSoon));
  });

  it("asks for a day and a time once booking is wired, and stays off until one is chosen", () => {
    const html = render(<BookingPanel {...panelProps} services={[service()]} onContinue={() => undefined} />, seedSlots(slotsFor([{ startsAt: "2026-12-10T12:00:00Z", endsAt: "2026-12-10T13:00:00Z" }])));
    expect(html).toContain(esc(en.tutoring.panel.pickATime));
  });

  it("asks for no times and says why while the service can't be booked", () => {
    const html = render(<BookingPanel {...panelProps} services={[service({ canBook: false })]} />);
    expect(html).not.toContain('data-testid="week-strip"');
    expect(html).toContain(esc(en.tutoring.panel.cannotBook));
    expect(html).toMatch(/data-testid="booking-continue"[^>]*disabled|disabled=""[^>]*data-testid="booking-continue"/);
    // The price and the way to message the tutor stay.
    expect(html).toContain('data-testid="booking-from"');
  });

  it("names the reason the API gives for a service that can't be booked, and nothing more", () => {
    for (const reason of ["MARKETPLACE_OFF", "MINORS_REQUIREMENTS_MISSING", "SERVICE_PAUSED", "PAYMENTS_OFF"] as const) {
      const html = render(<BookingPanel {...panelProps} services={[service({ canBook: false, bookingUnavailableReason: reason })]} />);
      expect(html).toContain(esc(en.tutoring.panel.unavailable[reason]));
      expect(html).not.toContain(esc(en.tutoring.panel.cannotBook));
    }
    // A reason this app has no words for is not guessed: the general sentence stands.
    const unknown = render(<BookingPanel {...panelProps} services={[service({ canBook: false, bookingUnavailableReason: "SOMETHING_NEW" as never })]} />);
    expect(unknown).toContain(esc(en.tutoring.panel.cannotBook));
  });

  it("shows the lowest price of the services and no panel for a tutor without an individual service", () => {
    const html = render(<BookingPanel {...panelProps} services={[service()]} />);
    expect(html).toContain("From");
    expect(html).toContain("1,400.00");
    expect(html).toContain("30 min");
    expect(render(<BookingPanel {...panelProps} services={[]} />)).toBe("");
    expect(render(<BookingPanel {...panelProps} services={[service({ teachingType: "GROUP" })]} />)).toBe("");
    expect(render(<BookingPanel {...panelProps} services={undefined} />)).toBe("");
  });

  it("offers a choice of lengths and kinds only when there is one", () => {
    const one = render(<BookingPanel {...panelProps} services={[service({ prices: [{ durationMinutes: 60, priceMinor: 1, currencyCode: "KES" }] })]} />);
    expect(one).not.toContain(esc(en.tutoring.panel.length));
    const many = render(<BookingPanel {...panelProps} services={[service(), service({ id: OTHER, deliveryMode: "HOME", mediaFormat: undefined })]} />);
    expect(many).toContain(esc(en.tutoring.panel.length));
    expect(many).toContain(esc(en.tutoring.panel.service));
  });
});

describe("the tutor's profile page", () => {
  const profile: DirectoryProfile = {
    tutorId: TUTOR,
    displayName: "Amina W.",
    verified: true,
    headline: "Maths for teenagers",
    bio: "Call me <b>now</b>",
    yearsExperience: 6,
    subjects: [{ name: "Maths", curriculumSubject: { id: "cs", name: { en: "Mathematics" } }, levelFrom: { id: "g7", sequence: 7, name: { en: "Grade 7" } }, levelTo: { id: "g8", sequence: 8, name: { en: "Grade 8" } } }],
    languages: [{ languageCode: "sw", proficiency: "NATIVE" }],
    locations: [{ id: "p", area: { id: "a", name: { en: "North Ward" } }, primary: true }],
    settings: { teachesOnline: true, teachesInPerson: false, ageGroups: ["PRIMARY"], acceptingLearners: true },
    availability: [],
    services: [service()],
    qualifications: [
      { type: "DEGREE", title: "BSc Mathematics", institution: "University of Nairobi", yearAwarded: 2015 },
      { type: "TEACHING_LICENSE", title: "Secondary teaching licence", institution: "Teachers Service Commission", yearAwarded: 2018 },
    ],
  };
  const seed = (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(dk.profile(TUTOR), profile);
    client.setQueryData(dk.curriculum, {
      subjects: [{ id: "cs", versionId: "v1", name: { en: "Mathematics" } }],
      levels: [
        { id: "g7", versionId: "v1", sequence: 7, name: { en: "Grade 7" } },
        { id: "g8", versionId: "v1", sequence: 8, name: { en: "Grade 8" } },
      ],
    });
  };
  const html = render(<DirectoryTutor tutorId={TUTOR} today={TODAY} />, seed);

  it("has the benchmark's blocks: header actions, about, services, subjects and grades, education, location and languages", () => {
    const p = en.tutorDirectory.profile;
    expect(html).toContain(">Amina W.<");
    expect(html).toContain(en.tutoring.save.saveShort);
    expect(html).toContain(en.tutoring.share.label);
    for (const heading of [p.about, p.services, p.subjectsAndGrades, p.education, p.places, p.languages]) expect(html).toContain(esc(heading));
  });

  it("shows one block per active service with its kind, words, lengths and prices", () => {
    expect(html).toContain('data-testid="profile-service"');
    expect(html).toContain("Calm, step by step");
    expect(html).toContain("30 min");
    expect(html).toContain("2,500.00");
    expect(html).toContain(esc("Book at least 12 hours ahead."));
  });

  it("groups the subjects under each level they are taught at, each opened on its own", () => {
    expect(html).toContain('data-testid="profile-levels"');
    expect(html).toContain("Grade 7");
    expect(html).toContain("Grade 8");
    expect(html).toContain('aria-expanded="false"');
  });

  it("lists verified qualifications as type, title, institution and year, grouped", () => {
    expect(html).toContain(en.tutorDirectory.profile.educationGroup);
    expect(html).toContain(en.tutorDirectory.profile.certificationsGroup);
    expect(html).toContain("BSc Mathematics");
    expect(html).toContain("University of Nairobi");
    expect(html).toContain("2015");
    expect(html).toContain("Teaching licence");
  });

  it("is the tutor's words as plain text and puts the booking panel beside the profile", () => {
    expect(html).toContain("&lt;b&gt;now&lt;/b&gt;");
    expect(html).toContain('data-testid="booking-panel"');
    expect(html).not.toMatch(/mailto:|tel:|href="\/messages/);
  });
});

describe("the profile's contact button follows the booking panel", () => {
  const inquiry = { mayInquire: true, isTutor: false, familyNotice: { versionId: "v", title: "t", body: "b" }, dailyNewInquiries: 5, firstMessageMaxChars: 1000, ageBands: ["PRIMARY"] };
  const base: DirectoryProfile = { tutorId: TUTOR, displayName: "Amina W.", verified: true, subjects: [{ name: "Maths" }], settings: { acceptingLearners: true }, services: [] };
  const seed = (profile: DirectoryProfile) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(dk.profile(TUTOR), profile);
    client.setQueryData(tik.capabilities, inquiry);
  };

  it("no services: there is no panel, so the contact button is offered with the profile", () => {
    const html = render(<DirectoryTutor tutorId={TUTOR} today={TODAY} />, seed(base));
    expect(html).not.toContain('data-testid="booking-panel"');
    expect(html).toContain('data-testid="contact-tutor"');
  });

  it("only group or paused services: still no panel, still the contact button", () => {
    const html = render(<DirectoryTutor tutorId={TUTOR} today={TODAY} />, seed({ ...base, services: [service({ teachingType: "GROUP" })] }));
    expect(html).not.toContain('data-testid="booking-panel"');
    expect(html).toContain('data-testid="contact-tutor"');
  });

  it("with a panel, it offers the one Message tutor button and the profile block keeps no second one", () => {
    const html = render(<DirectoryTutor tutorId={TUTOR} today={TODAY} />, seed({ ...base, services: [service()] }));
    expect(html).toContain('data-testid="booking-panel"');
    expect(html).not.toContain('data-testid="contact-tutor"');
    expect(html.match(/data-testid="message-tutor"/g)).toHaveLength(1);
  });
});

describe("the saved tutors", () => {
  const seed = (pages: DirectoryCard[][], c = caps()) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, c);
    client.setQueryData(tgk.saved, { pages: pages.map((items) => ({ items })), pageParams: pages.map(() => undefined) });
  };

  it("shows the saved tutors as the same cards, with their hearts pressed", () => {
    const html = render(<SavedView />, seed([[{ ...card, saved: true }, { ...card, saved: true, tutorId: OTHER, displayName: "Brian K." }]]));
    expect(html).toContain("Amina W.");
    expect(html).toContain("Brian K.");
    expect(html).toContain('aria-pressed="true"');
    expect(html).toContain('data-testid="tutoring-tabs"');
  });

  it("says what to do when nothing is saved", () => {
    const html = render(<SavedView />, seed([[]]));
    expect(html).toContain(esc(en.tutoring.saved.empty));
    expect(html).toContain('href="/tutor-directory"');
  });

  it("draws nothing, not even the tabs, for somebody the API does not let in", () => {
    const off = render(<SavedView />, seed([[card]], caps({ enabled: false })));
    expect(off).toContain('data-testid="nothing-here"');
    expect(off).not.toContain("tutoring-tabs");
    expect(off).not.toContain("Amina W.");
    const unverified = render(<SavedView />, seed([[card]], caps({ mayUse: false })));
    expect(unverified).not.toContain("tutoring-tabs");
    expect(unverified).not.toContain("Amina W.");
  });
});

describe("my children", () => {
  const learners: Learner[] = [
    { id: "l1", kind: "LINKED", firstName: "Liya", ageYears: 9, gradeLabel: "Grade 4" },
    { id: "l2", kind: "OWN", firstName: "Sara", ageYears: 7, birthMonth: 3, birthYear: 2019, grade: { id: "g", name: { en: "Grade 2" } } },
  ];
  const seed = (items: Learner[]) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(tgk.learners, { items });
  };

  it("shows linked children read only and added children with edit and remove", () => {
    const html = render(<LearnersView now={{ year: 2026, month: 12 }} />, seed(learners));
    expect(html).toContain(en.tutoring.learners.fromSchool);
    expect(html).toContain("Liya");
    expect(html).toContain("Sara");
    expect(html).toContain("Age 7");
    expect(html).toContain("Grade 2");
    expect(html).toContain("March 2019");
    expect(html).toContain(esc("Edit Sara"));
    expect(html).toContain(esc("Remove Sara"));
    expect(html).not.toContain(esc("Edit Liya"));
    expect(html).not.toContain(esc("Remove Liya"));
  });

  it("offers to add the first child when there is none", () => {
    const html = render(<LearnersView />, seed([]));
    expect(html).toContain(esc(en.tutoring.learners.empty));
    expect(html).toContain(en.tutoring.learners.add);
  });

  it("asks only for a first name, a month and year of birth and a grade", () => {
    const html = render(<LearnerDialog now={{ year: 2026, month: 12 }} onClose={() => undefined} />);
    expect(html).toContain(en.tutoring.learners.firstName);
    expect(html).toContain(en.tutoring.learners.birthMonth);
    expect(html).toContain(en.tutoring.learners.birthYear);
    const labels = [...html.matchAll(/<label[^>]*>(.*?)<\/label>/g)].map((m) => m[1]);
    expect(labels).toEqual([en.tutoring.learners.firstName, en.tutoring.learners.birthMonth, en.tutoring.learners.birthYear]);
  });

  it("fills the form of a child being edited", () => {
    const html = render(<LearnerDialog learner={learners[1]!} now={{ year: 2026, month: 12 }} onClose={() => undefined} />);
    expect(html).toContain('value="Sara"');
    expect(html).toContain('value="2019"');
  });
});

describe("group classes", () => {
  const seed = (client: QueryClient) => client.setQueryData(dk.capabilities, caps());

  it("is the page of the final design with every control off, and asks the API for nothing", () => {
    let cache: QueryClient | undefined;
    const html = render(<GroupClassesView />, (client) => {
      seed(client);
      cache = client;
    });
    expect(html).toContain('data-testid="group-classes"');
    expect(html).toContain(esc(en.tutoring.groups.coming));
    expect(html).toContain("<fieldset disabled");
    expect(html).toContain('role="search"');
    expect(html).toContain('data-testid="tutoring-tabs"');
    // Only the gate's own capabilities (and the place of the country) are in memory: no search, no list, no learners.
    const keys = (cache?.getQueryCache().getAll() ?? []).map((q) => JSON.stringify(q.queryKey));
    expect(keys.filter((key) => !key.includes("capabilities") && !key.includes("meta") && !key.includes("reference"))).toEqual([]);
  });

  it("draws cards from a view model, with the picture as a THUMB, a tutor badge only for a verified tutor and no rating", () => {
    const model = {
      id: "c1",
      title: "Multiplication boot camp",
      imageMediaId: PHOTO,
      pricePerSession: { durationMinutes: 25, priceMinor: 125000, currencyCode: "KES" },
      sessionMinutes: 25,
      levels: "Grade 3 to Grade 6",
      tutor: { name: "Amina W.", verified: true },
      nextTimes: ["Tue 16:00", "Tue 17:00"],
    };
    const html = render(<GroupClassCard model={model} />);
    expect(html).toContain('data-variant="THUMB"');
    expect(html).toContain("Multiplication boot camp");
    expect(html).toContain("1,250.00");
    expect(html).toContain("Grade 3 to Grade 6");
    expect(html).toContain("Tue 16:00");
    expect(html).toContain(en.tutorDirectory.verified);
    expect(render(<GroupClassCard model={{ ...model, tutor: { name: "Amina W.", verified: false } }} />)).not.toContain(en.tutorDirectory.verified);
    expect(html.toLowerCase()).not.toMatch(/rating|stars?\b/);
    const cards = render(<GroupClassesView classes={[model]} />, seed);
    expect(cards).toContain('data-testid="group-class-card"');
    expect(cards).not.toContain(esc(en.tutoring.groups.coming));
  });
});

describe("the navigation of the tutors area", () => {
  it("has the five tabs, lights the one of the page and is a labelled navigation", () => {
    pathname = "/tutoring/saved";
    const html = render(<TutoringTabs />);
    for (const href of ["/tutor-directory", "/tutoring/group-classes", "/tutoring/lessons", "/tutoring/saved", "/tutoring/children"]) expect(html).toContain(`href="${href}"`);
    expect(html).toContain(`aria-label="${en.tutoring.tabs.label}"`);
    expect(html.slice(html.indexOf('aria-current="page"') - 120, html.indexOf('aria-current="page"'))).toContain('href="/tutoring/saved"');
    expect(html.match(/aria-current/g)).toHaveLength(1);
  });

  it("keeps Find a tutor lit on a tutor's profile too", () => {
    expect(activeTab("/tutor-directory")).toBe("find");
    expect(activeTab("/tutor-directory/abc")).toBe("find");
    expect(activeTab("/tutoring/children")).toBe("children");
    // "My lessons" is lit on a lesson's page, and Find a tutor on the confirm page of a booking (M46).
    expect(activeTab("/tutoring/lessons")).toBe("lessons");
    expect(activeTab("/tutoring/lessons/abc")).toBe("lessons");
    expect(activeTab("/tutoring/book/abc/def")).toBe("find");
    expect(activeTab("/family")).toBeNull();
  });
});
