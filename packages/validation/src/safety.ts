/**
 * The "if you or someone you know is in danger" line of the sign-in screens (Safeguarding_Rules decision 10): the country's text
 * from the public `GET /safety/emergency-info`, exactly as the API wrote it, else a static translated generic sentence. Pure
 * (no framework), so web and mobile share one rule.
 */
export type SafetyLine =
  /** Nothing to show yet: the country or its text is still being asked for (no flash of the generic sentence). */
  | { kind: 'loading' }
  /** The country's own text. */
  | { kind: 'text'; text: string }
  /** The generic translated sentence: the call failed, or the country has no text. Never another country's text. */
  | { kind: 'fallback' };

export interface SafetyLineInput {
  /** `GET /meta` (which names the platform default country) is still loading. */
  countryPending: boolean;
  /** The country that applies (the platform default), when known. */
  country?: string | null | undefined;
  /** The emergency-information call is still loading. */
  infoPending?: boolean | undefined;
  /** The text the API sent, when it sent one. */
  text?: string | null | undefined;
}

export function safetyLine(input: SafetyLineInput): SafetyLine {
  const text = input.text?.trim();
  if (text) return { kind: 'text', text };
  if (input.countryPending) return { kind: 'loading' };
  if (input.country && input.infoPending) return { kind: 'loading' };
  return { kind: 'fallback' };
}
