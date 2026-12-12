import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { rvk } from "@/lib/reviews/queries";
import type { OwnReview, PublicReview, ReviewState, TutorReviews } from "@/lib/reviews/types";
import { ProfileReviews, RatingSummary, ReviewItem } from "./public-reviews";
import { ReviewPanel } from "./review-panel";
import { StarPicker, StarRow } from "./stars";
import { TutorReviewsTab } from "./tutor-reviews-tab";

vi.mock("@/components/calendar-preference", () => ({ useFormatDate: () => (date: string) => date, useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"] }) }));
vi.mock("@/components/display-context", () => ({
  useDisplayPlace: () => ({ countryCode: "KE", timeZone: "Africa/Nairobi", defaultCalendar: "gregorian", calendars: ["gregorian"], languageCodes: ["sw"], defaultLanguageCode: "sw", phoneCountryCode: "+254" }),
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/tutor-directory",
  useRouter: () => ({ push: () => undefined, back: () => undefined }),
}));
vi.mock("@/components/school/form-dialog", () => ({
  FormDialog: ({ title, children }: { title: string; children: React.ReactNode }) => (
    <form aria-label={title} data-testid="dialog">
      {children}
    </form>
  ),
}));

const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const BOOKING = "7c3f2e74-3333-4444-8555-666677778888";

function render(node: React.ReactNode, locale: "en" | "am" = "en", seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]} timeZone="UTC">
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const review = (over: Partial<PublicReview> = {}): PublicReview => ({
  id: "rv-1",
  authorRole: "PARENT",
  grade: { en: "Grade 6" },
  subject: "Maths",
  rating: 4,
  body: "Patient and clear.",
  createdAt: "2026-12-10T09:00:00Z",
  edited: false,
  ...over,
});

const own = (over: Partial<OwnReview> = {}): OwnReview => ({ id: "own-1", rating: 5, text: "Wonderful", status: "PUBLISHED", canEdit: false, canWithdraw: true, ...over }) as OwnReview;

describe("the stars", () => {
  it("are one picture with a text alternative and decorative stars", () => {
    const html = render(<StarRow value={4.5} />);
    expect(html).toContain('role="img"');
    expect(html).toContain("Rated 4.5 out of 5");
    expect(html).toContain('data-stars="5"');
    expect(html.match(/aria-hidden="true"/g)?.length).toBe(5);
  });

  it("are a radio group of five with a legend, one real radio per star and an error that is announced", () => {
    const html = render(<StarPicker value={3} onChange={() => undefined} legend="Your rating" error="Choose a rating" />);
    expect(html).toContain("<fieldset");
    expect(html).toContain("<legend");
    expect(html.match(/type="radio"/g)).toHaveLength(5);
    expect(html).toContain('aria-label="1 star"');
    expect(html).toContain('aria-label="5 stars"');
    expect(html.match(/checked=""/g)).toHaveLength(1);
    expect(html).toContain('role="alert"');
    expect(html).toContain("size-11");
  });
});

describe("the rating on a card and a profile", () => {
  it("draws nothing at all until the API sends a rating or a count (never a zero, never a note)", () => {
    expect(render(<RatingSummary rating={undefined} recentlyBooked={undefined} />)).toBe("");
  });

  it("shows the average and the count, and the recently-booked count, exactly as sent", () => {
    const html = render(<RatingSummary rating={{ average: 4.5, count: 12 }} recentlyBooked={7} />);
    expect(html).toContain("4.5");
    expect(html).toContain("12 reviews");
    expect(html).toContain("Booked 7 times in the last 90 days");
    expect(render(<RatingSummary rating={{ average: 5, count: 1 }} recentlyBooked={undefined} />)).toContain("1 review");
  });

  it("is in the person's language", () => {
    expect(render(<RatingSummary rating={{ average: 4, count: 3 }} recentlyBooked={undefined} />, "am")).toContain("3 ግምገማዎች");
  });
});

describe("a review as the public reads it", () => {
  it("shows a role label, the grade, the subject, the stars, the words and the tutor's reply: no name", () => {
    const html = render(<ReviewItem review={review({ reply: { body: "Thank you!", at: "2026-12-11T09:00:00Z" } })} />);
    expect(html).toContain("Parent · Grade 6 · Maths");
    expect(html).toContain("Patient and clear.");
    expect(html).toContain("Reply from the tutor");
    expect(html).toContain("Thank you!");
    expect(html).toContain("Rated 4 out of 5");
    expect(html).not.toContain("report-review");
  });

  it("falls back to the age group when there is no grade, and labels a learner", () => {
    const html = render(<ReviewItem review={review({ authorRole: "LEARNER", grade: undefined, ageBand: "AGE_10_TO_12" })} />);
    expect(html).toContain("Learner · 10 to 12 · Maths");
  });

  it("shows the words as text, never as markup or a link", () => {
    const html = render(<ReviewItem review={review({ body: "<b>bold</b> https://example.test/x" })} />);
    expect(html).toContain("&lt;b&gt;bold&lt;/b&gt;");
    expect(html).not.toContain("<a ");
  });

  it("offers Report only where it is the public list", () => {
    expect(render(<ReviewItem review={review()} reportable />)).toContain('data-testid="report-review"');
  });
});

describe("the reviews of a profile", () => {
  it("ask for nothing and draw nothing without a rating", () => {
    expect(render(<ProfileReviews tutorId={TUTOR} rating={undefined} />)).toBe("");
  });

  it("list the reviews of the page the API sent, newest first, under the summary", () => {
    const html = render(<ProfileReviews tutorId={TUTOR} rating={{ average: 4.5, count: 2 }} />, "en", (client) =>
      client.setQueryData(rvk.profile(TUTOR), { pages: [{ items: [review({ id: "a", body: "First words" }), review({ id: "b", body: "Second words" })] }], pageParams: [undefined] }),
    );
    expect(html).toContain('data-testid="profile-reviews"');
    expect(html.indexOf("First words")).toBeLessThan(html.indexOf("Second words"));
    expect(html.match(/data-testid="report-review"/g)).toHaveLength(2);
  });
});

describe("the family's panel on a lesson or a class", () => {
  const source = { kind: "booking", id: BOOKING } as const;

  it("is absent while the API sends no state (reviews off in the country): no note, no button", () => {
    expect(render(<ReviewPanel source={source} state={undefined} />)).toBe("");
    expect(render(<ReviewPanel source={source} state={{ canReview: false }} />)).toBe("");
  });

  it("offers Rate while canReview is true, with the end of the window", () => {
    const state: ReviewState = { canReview: true, reviewUntil: "2026-12-30T10:00:00Z" };
    const html = render(<ReviewPanel source={source} state={state} />);
    expect(html).toContain('data-control="write"');
    expect(html).toContain("Rate this lesson");
    expect(html).toContain("You can review until");
    expect(render(<ReviewPanel source={{ kind: "enrolment", id: BOOKING }} state={state} />)).toContain("Rate this class");
  });

  it("shows the family's own review with Edit only while canEdit and Withdraw while canWithdraw", () => {
    const withEdit = render(<ReviewPanel source={source} state={{ canReview: false, review: own({ canEdit: true, editableUntil: "2026-12-30T10:00:00Z" }) }} />);
    expect(withEdit).toContain("Wonderful");
    expect(withEdit).toContain('data-testid="edit-review"');
    expect(withEdit).toContain('data-testid="withdraw-review"');
    const locked = render(<ReviewPanel source={source} state={{ canReview: false, review: own({ canEdit: false, canWithdraw: false, reply: { body: "Thank you", at: "2026-12-11T09:00:00Z" } }) }} />);
    expect(locked).not.toContain('data-testid="edit-review"');
    expect(locked).not.toContain('data-testid="withdraw-review"');
    expect(locked).toContain("Thank you");
  });

  it("says nothing of why a review is hidden, and shows a withdrawn one as withdrawn", () => {
    const hidden = render(<ReviewPanel source={source} state={{ canReview: false, review: own({ status: "HIDDEN_BY_MODERATION" }) }} />);
    expect(hidden).toContain("not shown to other families at the moment");
    expect(hidden.replace(/<[^>]*>/g, " ")).not.toMatch(/moderat|report|policy/i);
    const withdrawn = render(<ReviewPanel source={source} state={{ canReview: false, review: own({ status: "WITHDRAWN", text: undefined }) }} />);
    expect(withdrawn).toContain('data-testid="review-withdrawn"');
  });
});

describe("the tutor's reviews", () => {
  const page = (over: Partial<TutorReviews> = {}): TutorReviews => ({
    summary: { count: 3, average: 4.7, publicMinimum: 3, shownPublicly: true, reviewsEnabled: true },
    items: [
      { id: "t1", rating: 5, text: "Lovely", authorRole: "PARENT", grade: { en: "Grade 6" }, subject: "Maths", createdAt: "2026-12-10T09:00:00Z", edited: false, canReply: true },
      { id: "t2", rating: 4, text: "Good", authorRole: "LEARNER", subject: "Maths", createdAt: "2026-12-09T09:00:00Z", edited: false, canReply: false, reply: { body: "Thanks", at: "2026-12-10T09:00:00Z" } },
    ],
    ...over,
  });
  const tab = (data: TutorReviews) => render(<TutorReviewsTab />, "en", (client) => client.setQueryData(rvk.tutor, { pages: [data], pageParams: [undefined] }));

  it("shows the summary, the reviews, Reply only where the tutor has not replied, and no author", () => {
    const html = tab(page());
    expect(html).toContain("4.7");
    expect(html).toContain("3 reviews");
    expect(html).toContain("Families see your rating and these reviews on your profile.");
    expect(html.match(/data-testid="reply-review"/g)).toHaveLength(1);
    expect(html).toContain("Thanks");
    // the tutor may report a review about them
    expect(html.match(/data-testid="report-review"/g)).toHaveLength(2);
  });

  it("before the reviews are public shows no review and no count, only when they will be", () => {
    const html = tab(page({ summary: { count: 0, publicMinimum: 3, shownPublicly: false, reviewsEnabled: true }, items: [] }));
    expect(html).toContain("once at least 3 different families have reviewed you");
    expect(html).not.toContain('data-testid="tutor-summary"');
    expect(html).not.toContain("No reviews yet");
  });

  it("says reviews are off when the API says so, and an empty list is told what to expect", () => {
    expect(tab(page({ summary: { count: 0, publicMinimum: 3, shownPublicly: false, reviewsEnabled: false }, items: [] }))).toContain("Reviews are not open in your country yet.");
    expect(tab(page({ summary: { count: 0, publicMinimum: 3, shownPublicly: true, reviewsEnabled: true }, items: [] }))).toContain("No reviews yet");
  });
});
