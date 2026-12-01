import { emailSchema, phoneSchema, type CountryCode } from './index';
import type { ContactDestination } from './guardians-core';

/**
 * The guardian helpers. Everything that needs no schema lives in `guardians-core.ts` (re-exported here); this file adds
 * the one function that reads a phone or an email, which pulls in zod and the phone-number library. A screen that
 * wants to keep those out of its first load imports the core and loads this file when the person submits.
 */
export * from './guardians-core';

export type ParsedDestination =
  | { ok: true; destination: ContactDestination }
  | { ok: false; key: 'validation.phone' | 'validation.email' | 'validation.required' };

/**
 * Reads what an adult typed in a single "phone or email" field: anything with an `@` is an email,
 * everything else a phone number in `country`. The server validates again.
 */
export function parseDestinationInput(input: string, country: CountryCode | undefined): ParsedDestination {
  const value = input.trim();
  if (!value) return { ok: false, key: 'validation.required' };
  if (value.includes('@')) {
    const parsed = emailSchema.safeParse(value);
    return parsed.success ? { ok: true, destination: { email: parsed.data } } : { ok: false, key: 'validation.email' };
  }
  const parsed = phoneSchema(country).safeParse(value);
  return parsed.success ? { ok: true, destination: { phone: parsed.data } } : { ok: false, key: 'validation.phone' };
}
