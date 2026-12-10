/**
 * EXTENSION POINT, not built (API gap): the tutor terms (M27 part A, `GET/POST /tutors/me/terms`) are on another branch and not
 * in the API this screen was built against. When the API requires the tutor to accept the terms before the listing can be
 * paid for or shown, that requirement belongs here: this component wraps the buttons that start the trial or ask for an invoice,
 * and should show the acceptance step (the terms text and one accept button, then `POST /tutors/me/terms`) instead of its
 * children until the API says the terms are accepted. Until then it shows its children unchanged, and the API's own refusal
 * (shown by the card as the API's sentence) is what a tutor would meet.
 */
export function TermsGate({ children }: { children: React.ReactNode }) {
  return <>{children}</>;
}
