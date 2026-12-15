import { PASSWORD_MAX } from "@school/validation/constants";
import { parseCountryCode } from "./country-input";

/** Nothing legitimate is longer: an identifier of 254 characters and a password of 128, each character escaped as `\uXXXX`, and the keys. */
export const PASSWORD_SIGN_IN_BODY_LIMIT = 4096;

/** The API's limit for the identifier (an e-mail address, a phone number or a username). */
export const IDENTIFIER_MAX = 254;

export interface PasswordSignInInput {
  identifier: string;
  password: string;
  country?: string;
}

/**
 * What the password sign-in route forwards to the API: exactly `{ identifier, password, country? }`. The identifier is trimmed
 * and must be 1 to 254 characters, the password 1 to 128 characters and is sent exactly as typed (never trimmed: spaces may be
 * part of it), the country only when it is two capital letters. Anything else (other fields, wrong types, an array) is dropped or
 * refused, so nothing but a sign-in attempt reaches the API. Null when the input cannot be one; the caller answers 400.
 */
export function parsePasswordSignInInput(input: unknown): PasswordSignInInput | null {
  if (typeof input !== "object" || input === null || Array.isArray(input)) return null;
  const record = input as Record<string, unknown>;
  const { identifier: rawIdentifier, password } = record;
  if (typeof rawIdentifier !== "string" || typeof password !== "string") return null;
  const identifier = rawIdentifier.trim();
  if (identifier.length === 0 || identifier.length > IDENTIFIER_MAX) return null;
  if (password.length === 0 || password.length > PASSWORD_MAX) return null;
  const country = parseCountryCode(record.country);
  return country ? { identifier, password, country } : { identifier, password };
}
