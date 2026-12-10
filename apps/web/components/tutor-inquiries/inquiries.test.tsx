import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { tik } from "@/lib/tutor-inquiries/keys";
import type { InquiryCapabilities, InquiryMessage, InquirySummary, InquiryView, TutorTerms } from "@/lib/tutor-inquiries/types";
import type { DirectoryProfile } from "@/lib/tutor-directory/types";
import { TermsCard, TermsGate } from "@/components/tutors/terms-gate";
import { InquiriesEntryCard } from "./entry-card";
import { ProfileActions } from "./contact-tutor";
import { ConversationView } from "./conversation-view";
import { InquiryInbox } from "./inbox-view";
import { InquiryGate } from "./inquiry-gate";
import { MessageList } from "./message-list";
import { NoticeCard } from "./notice-card";
import { CaseReadMessages, TutorCaseRead } from "@/components/moderation/tutor-case-read";

vi.mock("@/components/calendar-preference", () => ({ useFormatInstant: () => (instant: string) => instant }));
vi.mock("@/components/messaging/use-messaging", () => ({ usePollInterval: () => false, useDocumentHidden: () => false }));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  useRouter: () => ({ push: () => undefined }),
}));

const en = messages.en.tutorInquiries;
const esc = (text: string) => text.replace(/'/g, "&#x27;");
const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const INQUIRY = "6b2f1d63-2222-4333-8444-555566667777";
const CONVERSATION = "7c302e74-3333-4444-8555-666677778888";

const NOTICE = { versionId: "8d413f85-4444-4555-8666-777788889999", versionLabel: "2026-12-draft", languageCode: "en", title: "Before you contact a tutor", content: "Tutors are independent.\nLessons are agreed outside the platform." };
const caps = (over: Partial<InquiryCapabilities> = {}): InquiryCapabilities => ({
  mayInquire: true,
  isTutor: false,
  familyNotice: NOTICE,
  dailyNewInquiries: 5,
  firstMessageMaxChars: 1000,
  ageBands: ["PRIMARY", "LOWER_SECONDARY", "UPPER_SECONDARY", "ADULT"],
  ...over,
});
const summary = (over: Partial<InquirySummary> = {}): InquirySummary => ({
  id: INQUIRY,
  conversationId: CONVERSATION,
  myRole: "INQUIRER",
  status: "REPLIED",
  inquirerRole: "PARENT",
  ageBand: "LOWER_SECONDARY",
  subjectName: "Maths",
  counterpart: { role: "TUTOR", tutorId: TUTOR, displayName: "Amina W." },
  unread: 2,
  lastMessageAt: "2026-12-09T10:00:00Z",
  createdAt: "2026-12-01T00:00:00Z",
  ...over,
});
const view = (over: Partial<InquiryView> = {}, s: Partial<InquirySummary> = {}): InquiryView => ({
  summary: summary(s),
  canPost: true,
  canClose: true,
  canBlock: true,
  contactNoticeCount: 0,
  safetyNotice: NOTICE,
  ...over,
});
const msg = (id: string, over: Partial<InquiryMessage> = {}): InquiryMessage => ({
  id,
  mine: false,
  senderRole: "TUTOR",
  status: "SENT",
  body: "Hello",
  sentAt: "2026-12-09T09:00:00Z",
  safetyNotice: false,
  noticeKinds: [],
  ...over,
});
const profile: DirectoryProfile = { tutorId: TUTOR, displayName: "Amina W.", subjects: [{ name: "Maths" }], settings: { acceptingLearners: true } };

function render(node: React.ReactNode, seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}
const seedCaps = (c: InquiryCapabilities) => (client: QueryClient) => client.setQueryData(tik.capabilities, c);
const pagesOf = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });

describe("the gate and the ways in", () => {
  it("draws nothing at all until the capabilities answer, and one sentence for a person with no side", () => {
    expect(render(<InquiryGate>{() => <p>inside</p>}</InquiryGate>)).not.toContain("inside");
    const closed = render(<InquiryGate>{() => <p>inside</p>}</InquiryGate>, seedCaps(caps({ mayInquire: false })));
    expect(closed).toContain(esc(en.notAvailable));
    expect(closed).not.toContain("inside");
    expect(render(<InquiryGate>{() => <p>inside</p>}</InquiryGate>, seedCaps(caps()))).toContain("inside");
  });

  it("shows the account card only when the API gives this person a side", () => {
    expect(render(<InquiriesEntryCard />)).toBe("");
    expect(render(<InquiriesEntryCard />, seedCaps(caps({ mayInquire: false })))).toBe("");
    const html = render(<InquiriesEntryCard />, seedCaps(caps()));
    expect(html).toContain('href="/tutor-inquiries"');
    expect(render(<InquiriesEntryCard />, seedCaps(caps({ mayInquire: false, isTutor: true })))).toContain('data-testid="inquiries-entry"');
  });
});

describe("the tutor's public profile", () => {
  it("offers Contact only when the API says this person may and the tutor is taking learners", () => {
    const yes = render(<ProfileActions tutorId={TUTOR} profile={profile} />, seedCaps(caps()));
    expect(yes).toContain('data-testid="contact-tutor"');
    expect(yes).toContain('data-testid="report-tutor"');
    // Nothing known yet, a tutor's own account, or a person the API does not accept: no button, but Report stays.
    for (const seed of [undefined, seedCaps(caps({ mayInquire: false })), seedCaps(caps({ isTutor: true }))]) {
      const html = render(<ProfileActions tutorId={TUTOR} profile={profile} />, seed);
      expect(html).not.toContain('data-testid="contact-tutor"');
      expect(html).toContain('data-testid="report-tutor"');
    }
  });

  it("says a paused tutor is not taking inquiries instead of drawing the button", () => {
    const html = render(<ProfileActions tutorId={TUTOR} profile={{ ...profile, settings: { acceptingLearners: false } }} />, seedCaps(caps()));
    expect(html).toContain(en.profile.paused);
    expect(html).not.toContain('data-testid="contact-tutor"');
  });
});

describe("the inbox", () => {
  it("lists a family's inquiries with the tutor's public name, the subject and what is unread, and no words of a message", () => {
    const html = render(<InquiryInbox />, (client) => {
      seedCaps(caps())(client);
      client.setQueryData(tik.inbox("INQUIRER"), pagesOf([summary()]));
      client.setQueryData(tik.blocks, []);
    });
    expect(html).toContain("Amina W.");
    expect(html).toContain("Lower secondary school");
    expect(html).toContain("Maths");
    expect(html).toContain(`href="/tutor-inquiries/${INQUIRY}"`);
    expect(html).toContain('data-testid="inquiry-unread"');
    expect(html).not.toContain('data-testid="inquiry-side-TUTOR"');
    expect(html).not.toContain('data-testid="inquiry-blocks"');
  });

  it("shows a tutor only a role label, never a name, and the people they blocked", () => {
    const html = render(<InquiryInbox />, (client) => {
      seedCaps(caps({ mayInquire: false, isTutor: true }))(client);
      client.setQueryData(
        tik.inbox("TUTOR"),
        pagesOf([summary({ myRole: "TUTOR", status: "OPEN", counterpart: { role: "PARENT" }, unread: 0 }), summary({ id: CONVERSATION, myRole: "TUTOR", inquirerRole: "LEARNER", ageBand: "ADULT", status: "CLOSED", counterpart: { role: "LEARNER" }, subjectName: undefined })]),
      );
      client.setQueryData(tik.blocks, [{ id: TUTOR, blockedRole: "PARENT", createdAt: "2026-12-05T00:00:00Z" }]);
    });
    expect(html).toContain(en.role.PARENT);
    expect(html).toContain(en.role.LEARNER);
    expect(html).toContain(en.status.waitingForYou);
    expect(html).toContain(en.status.closed);
    expect(html).not.toContain("Amina");
    expect(html).toContain('data-testid="inquiry-unblock"');
    expect(html).toContain(en.blocks.role.PARENT);
  });

  it("says what to do next when a family has no inquiries yet", () => {
    const html = render(<InquiryInbox />, (client) => {
      seedCaps(caps())(client);
      client.setQueryData(tik.inbox("INQUIRER"), pagesOf([]));
      client.setQueryData(tik.blocks, []);
    });
    expect(html).toContain(en.empty.INQUIRER);
    expect(html).toContain('href="/tutor-directory"');
  });
});

describe("a conversation", () => {
  const seed = (v: InquiryView, items: InquiryMessage[]) => (client: QueryClient) => {
    seedCaps(caps())(client);
    client.setQueryData(tik.inquiry(INQUIRY), v);
    client.setQueryData(tik.messages(INQUIRY), pagesOf(items));
  };

  it("opens with the API's safety notice, shows messages as plain text and offers the composer", () => {
    const html = render(
      <ConversationView inquiryId={INQUIRY} />,
      seed(view(), [msg("b", { mine: true, body: "Is Saturday ok?\nThanks" }), msg("a", { body: "Call <b>0911</b> https://example.test/x" })]),
    );
    expect(html.indexOf('data-testid="inquiry-safety-notice"')).toBeLessThan(html.indexOf('data-testid="inquiry-messages"'));
    expect(html).toContain("Tutors are independent.");
    expect(html).toContain('data-testid="notice-draft"');
    expect(html).toContain("Call &lt;b&gt;0911&lt;/b&gt; https://example.test/x");
    expect(html).not.toMatch(/<a [^>]*href="https:\/\/example\.test/);
    expect(html).toContain('data-testid="inquiry-composer"');
    expect(html).toContain("Amina W.");
    // The titles of a conversation carry no words of it.
    expect(html).not.toContain("<title>");
  });

  it("shows the API's contact-details notice under the message it belongs to", () => {
    const html = render(<MessageList messages={[msg("a", { body: "text me", safetyNotice: true, noticeKinds: ["PHONE"], noticeText: "Be careful before sharing contact details." })]} otherLabel="Amina W." onReport={() => undefined} />);
    expect(html).toContain("Be careful before sharing contact details.");
    expect(html).toContain('role="note"');
  });

  it("shows a hidden message as a notice and never its text, and offers Report only on the other side's visible messages", () => {
    const html = render(<MessageList messages={[msg("a", { status: "HIDDEN", body: undefined }), msg("b", { mine: true, body: "mine" }), msg("c", { body: "theirs" })]} otherLabel="Parent" onReport={() => undefined} />);
    expect(html).toContain(en.messages.hidden);
    expect(html.match(/data-testid="inquiry-message-report"/g)).toHaveLength(1);
  });

  it("is read-only without a composer when the API says the caller cannot post, and says nothing of why", () => {
    const html = render(<ConversationView inquiryId={INQUIRY} />, seed(view({ canPost: false }), [msg("a")]));
    expect(html).toContain('data-state="readOnly"');
    expect(html).toContain(en.conversation.readOnly);
    expect(html).not.toContain('data-testid="inquiry-composer"');
    expect(html).not.toMatch(/subscription|lapsed|paused|listing/i);
  });

  it("tells a person who was blocked only that it is closed, and the blocker that they blocked", () => {
    const blocked = render(<ConversationView inquiryId={INQUIRY} />, seed(view({ canPost: false, canClose: false, canBlock: false }, { status: "CLOSED" }), [msg("a")]));
    expect(blocked).toContain(en.conversation.closed);
    expect(blocked).not.toContain(en.conversation.blockedByYou);
    expect(blocked).not.toContain('data-testid="inquiry-composer"');
    const blocker = render(<ConversationView inquiryId={INQUIRY} />, seed(view({ canPost: false, canClose: false, canBlock: false }, { status: "BLOCKED", closedReason: "BLOCKED" }), [msg("a")]));
    expect(blocker).toContain(en.conversation.blockedByYou);
  });

  it("draws the menu only with what the API allows, and gives the tutor no way to report a person but through a message", () => {
    const tutorSide = render(
      <ConversationView inquiryId={INQUIRY} />,
      seed(view({ canBlock: true }, { myRole: "TUTOR", inquirerRole: "PARENT", counterpart: { role: "PARENT" } }), [msg("a", { senderRole: "INQUIRER" })]),
    );
    expect(tutorSide).toContain("Parent");
    expect(tutorSide).not.toContain("Amina");
    const none = render(<ConversationView inquiryId={INQUIRY} />, seed(view({ canClose: false, canBlock: false }, { counterpart: { role: "TUTOR" } }), [msg("a")]));
    expect(none).not.toContain('data-testid="inquiry-menu"');
  });
});

describe("the notice card", () => {
  it("shows the API's words as plain text and marks a draft only when the label says so", () => {
    const html = render(<NoticeCard title="T <i>x</i>" content={"Line one\n<script>x</script>"} versionLabel="2026-12-draft" />);
    expect(html).toContain("&lt;script&gt;");
    expect(html).toContain("T &lt;i&gt;x&lt;/i&gt;");
    expect(html).toContain('data-testid="notice-draft"');
    expect(render(<NoticeCard title="T" content="C" versionLabel="2027-01" />)).not.toContain('data-testid="notice-draft"');
  });
});

describe("the tutor terms gate", () => {
  const terms = (accepted: boolean, over: Partial<TutorTerms> = {}): TutorTerms => ({ accepted, content: "DRAFT: terms text", effectiveFrom: "2026-01-01T00:00:00Z", languageCode: "en", title: "Terms for tutors", versionId: NOTICE.versionId, versionLabel: "2026-12-draft", ...over });

  it("hides the buttons behind one sentence until the API says accepted, and the card holds the terms and the one accept box", () => {
    const html = render(
      <>
        <TermsCard />
        <TermsGate><button>Submit</button></TermsGate>
      </>,
      (client) => client.setQueryData(tik.terms, terms(false)),
    );
    expect(html).toContain('data-testid="terms-gate"');
    expect(html).toContain("DRAFT: terms text");
    expect(html).toContain('data-testid="notice-draft"');
    expect(html).toContain('data-testid="terms-needed"');
    expect(html).not.toContain("Submit");
  });

  it("draws the terms once when several gates stand on the same page", () => {
    const html = render(
      <>
        <TermsCard />
        <TermsGate><button>Submit</button></TermsGate>
        <TermsGate><button>Subscribe</button></TermsGate>
      </>,
      (client) => client.setQueryData(tik.terms, terms(false)),
    );
    expect(html.match(/data-testid="terms-gate"/g)).toHaveLength(1);
    expect(html.match(/data-testid="terms-text"/g)).toHaveLength(1);
    expect(html.match(/data-testid="terms-needed"/g)).toHaveLength(2);
  });

  it("shows the buttons, and the terms to read again in the card, once they are accepted", () => {
    const html = render(
      <>
        <TermsCard />
        <TermsGate><button>Submit</button></TermsGate>
      </>,
      (client) => client.setQueryData(tik.terms, terms(true)),
    );
    expect(html).toContain("Submit");
    expect(html).not.toContain('data-testid="terms-gate"');
    expect(html).toContain('data-testid="terms-accepted"');
  });

  it("gives the text the language the API sent it in", () => {
    const html = render(<TermsCard />, (client) => client.setQueryData(tik.terms, terms(false, { languageCode: "am" })));
    expect(html).toMatch(/<section lang="am"/);
  });

  it("shows nothing but a loading state before the API answers", () => {
    const html = render(<TermsGate><button>Submit</button></TermsGate>);
    expect(html).not.toContain("Submit");
    expect(render(<TermsCard />)).toBe("");
  });
});

describe("the language of a notice", () => {
  it("is the language the API sent, not the page's", () => {
    expect(render(<NoticeCard title="T" content="C" versionLabel="2027-01" lang="am" />)).toMatch(/<section lang="am"/);
    expect(render(<NoticeCard title="T" content="C" versionLabel="2027-01" />)).not.toContain("lang=");
    const conversation = render(<ConversationView inquiryId={INQUIRY} />, (client) => {
      seedCaps(caps())(client);
      client.setQueryData(tik.inquiry(INQUIRY), { ...view(), safetyNotice: { ...NOTICE, languageCode: "am" } });
      client.setQueryData(tik.messages(INQUIRY), pagesOf([msg("a")]));
    });
    expect(conversation).toMatch(/<section lang="am"[^>]*data-testid="inquiry-safety-notice"/);
  });
});

describe("the moderator's case-bound read", () => {
  it("reads nothing until a reason is typed and the button pressed, and says every read is recorded", () => {
    const html = render(<TutorCaseRead caseId={INQUIRY} conversationId={CONVERSATION} />);
    expect(html).toContain('data-testid="tutor-case-reason"');
    expect(html).toContain('data-testid="tutor-case-read-button"');
    expect(html).toContain("disabled");
    expect(html).not.toContain('data-testid="tutor-case-messages"');
    expect(html).toContain(messages.en.moderation.tutorRead.intro);
  });
});

describe("the reported message in the case-bound read", () => {
  const read = (id: string, over: Record<string, unknown> = {}) => ({ id, senderUserId: "88888888-8888-4888-8888-888888888888", senderRole: "INQUIRER", status: "SENT", body: "text " + id, sentAt: "2026-12-09T09:00:00Z", noticeKinds: [], ...over });
  const page = { inquiryId: INQUIRY, tutorId: TUTOR, inquirerId: "88888888-8888-4888-8888-888888888888", inquirerRole: "PARENT" as const, ageBand: "PRIMARY" as const, status: "OPEN", items: [read("b"), read("a")] };

  it("marks the message the case is about, with a label from the catalog, and no other", () => {
    const html = renderToStaticMarkup(
      <NextIntlClientProvider locale="en" messages={messages.en}>
        <CaseReadMessages pages={[page]} inquirerRole="PARENT" targetId="b" />
      </NextIntlClientProvider>,
    );
    expect(html.match(/data-reported="true"/g)).toHaveLength(1);
    expect(html.match(/data-testid="tutor-case-reported"/g)).toHaveLength(1);
    expect(html).toContain(messages.en.moderation.tutorRead.reportedMessage);
    expect(html.indexOf('data-reported="true"')).toBeGreaterThan(html.indexOf("text a"));
  });

  it("marks nothing for a case about the tutor's profile", () => {
    const html = renderToStaticMarkup(
      <NextIntlClientProvider locale="en" messages={messages.en}>
        <CaseReadMessages pages={[page]} inquirerRole="PARENT" targetId="not-a-message" />
      </NextIntlClientProvider>,
    );
    expect(html).not.toContain('data-reported="true"');
    expect(html).not.toContain("tutor-case-reported");
  });
});
