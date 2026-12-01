/**
 * The platform user search takes exactly one criterion (a phone number, an e-mail address or a user id), matched
 * exactly. This is the pure part: what the person typed is checked and turned into the one query parameter the API
 * takes. The typed value lives in component state only (never a URL, storage, a persisted query key or a log).
 */
import type { CountryCode } from "@school/validation";
import { isUuid } from "./audit-filters";
import type { UserSearchQuery } from "./platform-admin";

export const SEARCH_KINDS = ["phone", "email", "id"] as const;
export type SearchKind = (typeof SEARCH_KINDS)[number];

export type SearchProblem = "required" | "phone" | "email" | "id";

export type ParsedSearch = { ok: true; query: UserSearchQuery } | { ok: false; problem: SearchProblem };

/**
 * `region` is the country a national phone number is read in (D42: from `GET /meta`, never a constant); `country`
 * is the same country's code as the API wants it.
 */
export async function parseUserSearch(
  kind: SearchKind,
  raw: string,
  options: { region?: CountryCode; country?: string } = {},
): Promise<ParsedSearch> {
  const value = raw.trim();
  if (!value) return { ok: false, problem: "required" };
  // Loaded on the first search, not with the screen (zod and the phone-number library are most of its weight).
  const { emailSchema, phoneSchema } = await import("@school/validation");
  switch (kind) {
    case "phone": {
      const parsed = phoneSchema(options.region).safeParse(value);
      if (!parsed.success) return { ok: false, problem: "phone" };
      return { ok: true, query: { phone: parsed.data, ...(options.country ? { country: options.country } : {}) } };
    }
    case "email": {
      const parsed = emailSchema.safeParse(value);
      return parsed.success ? { ok: true, query: { email: parsed.data } } : { ok: false, problem: "email" };
    }
    case "id":
      return isUuid(value) ? { ok: true, query: { id: value.toLowerCase() } } : { ok: false, problem: "id" };
  }
}

/** How many criteria a query carries (always one for a parsed search). */
export function criteriaCount(query: UserSearchQuery): number {
  return (["phone", "email", "id"] as const).filter((key) => key in query).length;
}
