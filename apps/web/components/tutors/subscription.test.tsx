import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ReturnOutcome } from "@/components/fees/payment-return";
import type { PaymentStatusView } from "@/lib/payments/queries";
import { sk, type ListingSubscription, type PlatformInvoice } from "@/lib/tutors/subscription";
import { tk } from "@/lib/tutors/queries";
import { InvoicePage } from "./invoice-detail";
import { InvoiceRow } from "./invoices-view";
import { DirectoryPreviewCard } from "./preview-card";
import { SubscriptionBody, SubscriptionCard } from "./subscription-card";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string) => `at ${instant}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ mediaId, alt }: { mediaId: string; alt: string }) => <span data-media={mediaId} role="img" aria-label={alt} />,
}));

const en = messages.en;
const am = messages.am;
/** The markup escapes apostrophes. */
const esc = (text: string) => text.replace(/'/g, "&#x27;");
const INVOICE = "7b2e1d63-2222-4333-8444-555566667777";
const PAYMENT = "9c3f2e74-3333-4444-8555-666677778888";

function render(node: React.ReactNode, seed?: (client: QueryClient) => void, locale: "en" | "am" = "en") {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  // The tutor terms are accepted here: the gate itself is tested with the inquiry screens.
  client.setQueryData(["tutors", "terms"], { accepted: true, content: "Terms", effectiveFrom: "2026-01-01T00:00:00Z", languageCode: "en", title: "Terms for tutors", versionId: "8d413f85-4444-4555-8666-777788889999", versionLabel: "2026-12" });
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={locale === "en" ? en : am}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const invoice = (over: Partial<PlatformInvoice> = {}): PlatformInvoice => ({
  id: INVOICE,
  invoiceNo: "PI-2026-000001",
  status: "ISSUED",
  subscriberType: "TUTOR",
  planCode: "TUTOR_PRO",
  billingPeriod: "MONTHLY",
  countryCode: "KE",
  currencyCode: "KES",
  amountMinor: 150000,
  dueDate: "2026-12-23",
  issuedAt: "2026-12-09T08:00:00Z",
  periodStart: "2026-12-09",
  periodEnd: "2027-01-08",
  ...over,
});

const sub = (over: Partial<ListingSubscription> = {}): ListingSubscription => ({
  state: "NONE",
  visible: false,
  canSubscribe: true,
  trialAvailable: true,
  trialDays: 14,
  price: { planCode: "TUTOR_PRO", billingPeriod: "MONTHLY", currencyCode: "KES", amountMinor: 150000 },
  ...over,
});

const headline = (html: string) => /data-headline="([A-Z_]+)"/.exec(html)?.[1];

describe("the listing and subscription card", () => {
  it("offers the trial and subscribing from the API's flags, with the price exactly as sent", () => {
    const html = render(<SubscriptionBody subscription={sub()} />);
    expect(headline(html)).toBe("NONE_TRIAL");
    expect(html).toContain('data-testid="tutor-subscription-trial"');
    expect(html).toContain('data-testid="tutor-subscription-subscribe"');
    expect(html).toContain("14 days");
    expect(html).toContain(en.tutors.subscription.price.period.MONTHLY);
    // KES 1,500.00 from 150000 minor units, formatted from the answer's own currency.
    expect(html).toMatch(/KES\s?1,500\.00/);
    expect(html).toContain(esc(en.tutors.subscription.visible.no));
  });

  it("offers no button the API did not allow, and says why", () => {
    const html = render(<SubscriptionBody subscription={sub({ canSubscribe: false, trialAvailable: false, blocked: "NOT_VERIFIED" })} />);
    expect(headline(html)).toBe("NONE_NOT_VERIFIED");
    expect(html).not.toContain("tutor-subscription-trial");
    expect(html).not.toContain("tutor-subscription-subscribe");
    expect(html).not.toContain("tutor-subscription-pay");
    expect(html).toContain(esc(en.tutors.subscription.headline.NONE_NOT_VERIFIED));
  });

  it("explains a country without a price and shows no price", () => {
    const html = render(<SubscriptionBody subscription={sub({ canSubscribe: false, trialAvailable: false, blocked: "NO_PRICE", price: undefined })} />);
    expect(headline(html)).toBe("NONE_NO_PRICE");
    expect(html).not.toContain('data-testid="tutor-subscription-price"');
    expect(html).not.toContain("tutor-subscription-subscribe");
  });

  it("says the listing is free where the platform runs it free, with nothing to subscribe to", () => {
    const html = render(<SubscriptionBody subscription={sub({ visible: true, canSubscribe: false, trialAvailable: false, blocked: "LISTING_FREE", price: undefined })} />);
    expect(headline(html)).toBe("NONE_LISTING_FREE");
    expect(html).toContain(esc(en.tutors.subscription.headline.NONE_LISTING_FREE));
    expect(html).not.toContain("tutor-subscription-subscribe");
    expect(html).not.toContain("tutor-subscription-trial");
    expect(html).not.toContain('data-testid="tutor-subscription-price"');
  });

  it("says a listing in review has to be approved first", () => {
    const html = render(<SubscriptionBody subscription={sub({ canSubscribe: false, trialAvailable: false, blocked: "LISTING_NOT_APPROVED" })} />);
    expect(headline(html)).toBe("NONE_LISTING_NOT_APPROVED");
    expect(html).toContain(esc(en.tutors.subscription.headline.NONE_LISTING_NOT_APPROVED));
  });

  it("says a listing that is with a reviewer is in review, and one never sent has to be sent", () => {
    const blocked = sub({ canSubscribe: false, trialAvailable: false, blocked: "LISTING_NOT_APPROVED" });
    const inReview = render(<SubscriptionBody subscription={blocked} listingStatus="PENDING_REVIEW" />);
    expect(headline(inReview)).toBe("NONE_IN_REVIEW");
    expect(inReview).toContain(en.tutors.subscription.headline.NONE_IN_REVIEW);
    expect(render(<SubscriptionBody subscription={blocked} listingStatus="DRAFT" />)).toContain('data-headline="NONE_LISTING_NOT_APPROVED"');
  });

  it("shows a running trial with its end as the API sent it, and the way to pay for the next period", () => {
    const html = render(<SubscriptionBody subscription={sub({ state: "TRIALING", visible: true, trialAvailable: false, trialEndsAt: "2026-12-23T00:00:00Z" })} />);
    expect(headline(html)).toBe("TRIALING");
    expect(html).toContain("at 2026-12-23T00:00:00Z");
    expect(html).toContain(en.tutors.subscription.visible.yes);
    expect(html).not.toContain("tutor-subscription-trial");
    expect(html).toContain(en.tutors.subscription.action.subscribe.TRIALING);
  });

  it("shows an active period, and no button when the next period is paid", () => {
    const html = render(<SubscriptionBody subscription={sub({ state: "ACTIVE", visible: true, trialAvailable: false, periodEnd: "2027-01-09T00:00:00Z", canSubscribe: false, blocked: "PAID_AHEAD" })} />);
    expect(headline(html)).toBe("ACTIVE");
    expect(html).toContain("at 2027-01-09T00:00:00Z");
    expect(html).toContain(en.tutors.subscription.extra.PAID_AHEAD);
    expect(html).not.toContain("tutor-subscription-subscribe");
  });

  it("shows the grace as still listed until its date, and the way to pay", () => {
    const html = render(<SubscriptionBody subscription={sub({ state: "GRACE", visible: true, trialAvailable: false, graceEndsAt: "2027-01-16T00:00:00Z" })} />);
    expect(headline(html)).toBe("GRACE");
    expect(html).toContain("at 2027-01-16T00:00:00Z");
    expect(html).toContain(en.tutors.subscription.visible.yes);
    expect(html).toContain(en.tutors.subscription.action.subscribe.GRACE);
  });

  it("shows an ended subscription as hidden with the data kept", () => {
    const html = render(<SubscriptionBody subscription={sub({ state: "EXPIRED", visible: false, trialAvailable: false })} />);
    expect(headline(html)).toBe("EXPIRED");
    expect(html).toContain(esc(en.tutors.subscription.visible.no));
    expect(html).toContain(esc(en.tutors.subscription.headline.EXPIRED));
    expect(html).toContain(en.tutors.subscription.action.subscribe.EXPIRED);
  });

  it("shows the open invoice and pays it instead of asking for another", () => {
    const html = render(<SubscriptionBody subscription={sub({ state: "EXPIRED", trialAvailable: false, openInvoice: invoice() })} />);
    expect(html).toContain('data-testid="tutor-subscription-open"');
    expect(html).toContain("PI-2026-000001");
    expect(html).toContain('data-testid="tutor-subscription-pay"');
    expect(html).not.toContain("tutor-subscription-subscribe");
  });

  it("shows a promotion only as the API marks it, next to the usual price", () => {
    const price = { planCode: "TUTOR_PRO", billingPeriod: "MONTHLY", currencyCode: "KES", amountMinor: 100000, standardAmountMinor: 150000, promotional: true, promotionEndsAt: "2027-02-01T00:00:00Z" };
    const html = render(<SubscriptionBody subscription={sub({ price })} />);
    expect(html).toContain('data-testid="tutor-subscription-promotion"');
    expect(html).toMatch(/KES\s?1,500\.00/);
    expect(html).toContain("at 2027-02-01T00:00:00Z");
    expect(render(<SubscriptionBody subscription={sub()} />)).not.toContain("tutor-subscription-promotion");
  });

  it("states that paying never changes the order", () => {
    expect(render(<SubscriptionBody subscription={sub()} />)).toContain(en.tutors.subscription.neverRank);
  });

  it("links to the invoices and receipts", () => {
    expect(render(<SubscriptionBody subscription={sub()} />)).toContain('href="/tutor/invoices"');
  });

  it("is drawn from the cached answer, in both languages", () => {
    const seeded = (client: QueryClient) => client.setQueryData(sk.state, sub({ state: "ACTIVE", visible: true, trialAvailable: false, periodEnd: "2027-01-09T00:00:00Z" }));
    expect(render(<SubscriptionCard />, seeded)).toContain('data-testid="tutor-subscription"');
    expect(render(<SubscriptionCard />, seeded, "am")).toContain(am.tutors.subscription.title);
  });
});

describe("the directory preview's new reasons", () => {
  it.each(["NO_SUBSCRIPTION", "SUBSCRIPTION_ENDED"] as const)("says what to do about %s", (reason) => {
    const html = render(<DirectoryPreviewCard initiallyOpen />, (client) => client.setQueryData(tk.preview, { visible: false, hiddenReasons: [reason] }));
    expect(html).toContain(esc(en.tutors.preview.reason[reason]));
  });
});

describe("invoices and receipts", () => {
  it("lists an invoice with its number, period, amount and status, linking by id", () => {
    const html = render(<InvoiceRow invoice={invoice({ status: "PAID" })} />);
    expect(html).toContain(`href="/tutor/invoices/${INVOICE}"`);
    expect(html).toContain("PI-2026-000001");
    expect(html).toMatch(/KES\s?1,500\.00/);
    expect(html).toContain('data-kind="paid"');
  });

  it("shows a paid invoice as the receipt: paid date, provider and a print button", () => {
    const html = render(<InvoicePage invoice={invoice({ status: "PAID", paidAt: "2026-12-09T09:30:00Z", providerCode: "SIMULATED", paymentId: PAYMENT })} />);
    expect(html).toContain('data-kind="paid"');
    expect(html).toContain("Receipt for invoice PI-2026-000001");
    expect(html).toContain("at 2026-12-09T09:30:00Z");
    expect(html).toContain("Test payment (no real money)");
    expect(html).not.toContain("SIMULATED");
    expect(html).toContain('data-testid="tutor-invoice-print"');
    expect(html).not.toContain('data-testid="tutor-invoice-pay"');
    // The payment's id is not for the screen.
    expect(html).not.toContain(PAYMENT);
  });

  it("offers paying an open invoice, with its due date, and nothing to print", () => {
    const html = render(<InvoicePage invoice={invoice()} />);
    expect(html).toContain('data-testid="tutor-invoice-pay"');
    expect(html).toContain("2026-12-23");
    expect(html).not.toContain("tutor-invoice-print");
  });

  it("shows an invoice that was not paid in time as closed, with no way to pay it", () => {
    const html = render(<InvoicePage invoice={invoice({ status: "VOID", voidReasonCode: "EXPIRED", voidedAt: "2026-12-24T00:00:00Z" })} />);
    expect(html).toContain('data-kind="expired"');
    expect(html).not.toContain("tutor-invoice-pay");
    expect(html).toContain(en.tutors.subscription.invoice.status.expired);
  });

  it("shows a refund's reason from the API's code only", () => {
    const refunded = render(<InvoicePage invoice={invoice({ status: "VOID", voidReasonCode: "REFUNDED", voidedAt: "2026-12-24T00:00:00Z" })} />);
    expect(refunded).toContain(en.tutors.subscription.invoice.reason.REFUNDED);
    const free = render(<InvoicePage invoice={invoice({ status: "VOID", voidReasonCode: "somebody wrote this", voidedAt: "2026-12-24T00:00:00Z" })} />);
    expect(free).not.toContain("somebody wrote this");
  });

  it("shows the promotional price with the usual one", () => {
    const html = render(<InvoicePage invoice={invoice({ promotional: true, standardAmountMinor: 200000 })} />);
    expect(html).toMatch(/KES\s?2,000\.00/);
  });
});

describe("the return page for a tutor's payment", () => {
  afterEach(() => vi.unstubAllGlobals());
  const view = (patch: Partial<PaymentStatusView>): PaymentStatusView => ({ id: PAYMENT, status: "INITIATED", needsReview: false, amountMinor: 150000, currencyCode: "KES", ...patch }) as PaymentStatusView;
  const draw = (patch: Partial<PaymentStatusView>) => render(<ReturnOutcome view={view(patch)} invoiceId={INVOICE} kind="tutor" error={null} checking={false} onCheck={() => undefined} />);

  it("claims success only for a stored SUCCEEDED payment that needs no review, in the tutor's words", () => {
    const ok = draw({ status: "SUCCEEDED" });
    expect(ok).toContain('data-testid="payment-succeeded"');
    expect(ok).toContain(en.tutors.subscription.return.succeeded.title);
    expect(ok).toContain(`href="/tutor/invoices/${INVOICE}"`);
    expect(ok).toContain('href="/tutor"');
    expect(ok).not.toContain("/family/fees");
    expect(draw({ status: "SUCCEEDED", needsReview: true })).toContain('data-testid="payment-review"');
    expect(draw({ status: "INITIATED" })).toContain('data-testid="payment-pending"');
    expect(draw({ status: "SOMETHING_NEW" })).toContain('data-testid="payment-pending"');
    expect(draw({ status: "FAILED" })).toContain('data-testid="payment-failed"');
  });

  it("keeps the guardian's words and links for a school fee", () => {
    const html = render(<ReturnOutcome view={view({ status: "SUCCEEDED" })} invoiceId={INVOICE} error={null} checking={false} onCheck={() => undefined} />);
    expect(html).toContain(en.family.fees.paymentReturn.succeeded.title);
    expect(html).toContain(`href="/family/fees/invoices/${INVOICE}"`);
  });
});
