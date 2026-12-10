import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the money screens of the tutor's listing subscription (M27c): the price, the trial and grace lengths, the dates,
 * the amounts and the currency are the server's (an administrator edits them in the database), and a tutor's invoices and
 * payments are private. The general rules (no storage, address, title, toast or log; gcTime) are in `privacy.test.ts`, which
 * lists these files too. Source checks: a change that adds one of these has to explain itself here.
 */
const WEB = join(import.meta.dirname, "..", "..");
const read = (...parts: string[]) =>
  readFileSync(join(WEB, ...parts), "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");

const MONEY_SIDE = [
  ["components", "tutors", "subscription-card.tsx"],
  ["components", "tutors", "pay-invoice-dialog.tsx"],
  ["components", "tutors", "invoices-view.tsx"],
  ["components", "tutors", "invoice-detail.tsx"],
  ["components", "tutors", "invoice-parts.tsx"],
  ["lib", "tutors", "subscription.ts"],
];

describe("the listing subscription screens", () => {
  it("hold no price, no duration, no currency and no date or money arithmetic", () => {
    for (const parts of MONEY_SIDE) {
      const source = read(...parts);
      const where = parts.join("/");
      expect(source, where).not.toMatch(/["'`](ETB|USD|EUR|GBP|KES|UGX|TZS|NGN|ZAR)["'`]/);
      expect(source, where).not.toMatch(/\b\d+\s*(days?|months?|years?)\b/i);
      expect(source, where).not.toMatch(/Math\.(round|floor|ceil)|toFixed|\*\s*100\b|\/\s*100\b|\*\*/);
      expect(source, where).not.toMatch(/Date\.now|new Date\(|setDate|setMonth|addDays|getTime\(/);
    }
  });

  it("keep ids and nothing else in the query keys and in the addresses", () => {
    const source = read("lib", "tutors", "subscription.ts");
    const keys = source.slice(source.indexOf("export const sk"), source.indexOf("const api"));
    expect(keys).not.toMatch(/amount|price|number|invoiceNo|name|phone|email|title|note|reference|provider/i);
    expect(source).toMatch(/return `\/tutor\/invoices\/\$\{invoiceId\}`/);
  });

  it("send no body and no Idempotency-Key from the subscription calls: the server decides what is due", () => {
    expect(read("lib", "tutors", "subscription.ts")).not.toMatch(/Idempotency-Key|body:/);
  });

  it("start a payment of the invoice's id only, with a key kept for a retry, and leave only through the checked link", () => {
    const dialog = read("components", "tutors", "pay-invoice-dialog.tsx");
    expect(dialog).toMatch(/startPayment\(\{ payableType: "PLATFORM_INVOICE", payableId: invoice\.id \}, idempotencyKey\)/);
    expect(dialog).toMatch(/useTutorMutation\(/);
    expect(dialog).toMatch(/const next = afterStart\(payment\)/);
    expect(dialog).toMatch(/window\.location\.assign\(next\.url\)/);
    expect(dialog.match(/window\.location/g)).toHaveLength(1);
    // A second click is stopped before it is sent, and success is never claimed here: that is the return page's job.
    expect(dialog).toMatch(/useOnce\(\)/);
    expect(dialog).not.toMatch(/succeeded|SUCCEEDED|outcomeOf/);
  });

  it("remember only two ids and the word tutor for the return page", () => {
    expect(read("components", "tutors", "pay-invoice-dialog.tsx")).toMatch(/rememberPayment\(\{ paymentId: payment\.id, invoiceId: invoice\.id, kind: "tutor" \}\)/);
  });

  it("never show the payment's id, the provider's reference or a link", () => {
    for (const parts of MONEY_SIDE.slice(0, 5)) {
      const source = read(...parts);
      // The dialog hands the payment's id to the return memory and nowhere else.
      const text = parts.at(-1) === "pay-invoice-dialog.tsx" ? source.replace(/rememberPayment\(\{ paymentId: payment\.id/, "") : source;
      expect(text, parts.join("/")).not.toMatch(/paymentId|checkoutUrl|providerReference/);
    }
  });

  it("keep the tutor terms gate around the buttons that start the trial, ask for an invoice or submit the listing", () => {
    expect(read("components", "tutors", "terms-gate.tsx")).toMatch(/acceptTutorTerms\(terms\.versionId\)/);
    expect(read("components", "tutors", "subscription-card.tsx")).toMatch(/<TermsGate>/);
    expect(read("components", "tutors", "listing-tab.tsx")).toMatch(/<TermsGate>/);
  });

  it("show an invoice only by the id in its address, checked as a UUID", () => {
    const page = read("app", "[locale]", "(app)", "tutor", "invoices", "[invoiceId]", "page.tsx");
    expect(page).toMatch(/isUuid\(invoiceId\)/);
    expect(page).toMatch(/export async function generateMetadata\(\)/);
  });
});
