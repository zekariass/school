import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { qzk } from "@/lib/quizzes/keys";
import type { Review } from "@/lib/quizzes/student/types";
import { ChildReviewScreen } from "./child-review";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/family/quizzes",
  useRouter: () => ({ push: () => undefined }),
}));

const LOCALES = ["en", "am"] as const;
const IDS = { studentId: "k1", schoolId: "sch-1", quizId: "qz1" };

function render(locale: "en" | "am", seed: (client: QueryClient) => void = () => undefined) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  const errors: string[] = [];
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]} timeZone="UTC" onError={(error) => errors.push(error.message)}>
      <QueryClientProvider client={client}>
        <ChildReviewScreen {...IDS} />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
  expect(errors).toEqual([]);
  return html;
}

const review: Review = {
  quizId: "qz1", title: "Midterm", attemptId: "at-1", attemptNumber: 1, score: 1, maxScore: 3,
  questions: [
    { id: "q1", type: "SINGLE_CHOICE", prompt: "Pick", points: 2, options: [{ id: "a", text: "Half" }, { id: "b", text: "Third" }], targets: [], yourAnswer: { optionId: "b" }, correctAnswer: { optionId: "a" }, correct: false, pointsAwarded: 0, explanation: "Two halves." },
    { id: "q6", type: "ESSAY", prompt: "Explain", points: 1, options: [], targets: [], yourAnswer: { text: "Because" }, pointsAwarded: 1, feedback: "Well said" },
  ],
};

describe.each(LOCALES)("a guardian's page for the released answers in %s", (locale) => {
  it("shows exactly what the API released, in the child's words, and a way back to the child's exams", () => {
    const html = render(locale, (c) => c.setQueryData(qzk.childReview("sch-1", "qz1", "k1"), review));
    for (const text of ["Midterm", "Third", "Half", "Two halves.", "Well said"]) expect(html).toContain(text);
    expect(html.split('data-testid="review-released"').length - 1).toBe(1);
    expect(html).toContain('href="/family/exams/k1"');
    if (locale === "en") {
      expect(html).toContain("Your child&#x27;s answer");
      expect(html).not.toContain("Your answer");
      expect(html).toContain("The teacher&#x27;s feedback");
    }
  });

  it("shows nothing of a question before the API answered", () => {
    const waiting = render(locale);
    expect(waiting).not.toContain("quiz-review");
    expect(waiting).toContain('href="/family/exams/k1"');
  });
});
