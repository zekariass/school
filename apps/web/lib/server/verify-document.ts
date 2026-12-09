/**
 * The public check of a printed report card, transcript or fee receipt (`POST /api/v1/documents/verify`), called by the web
 * server for the page `/{locale}/verify/{token}`.
 *
 * The token is a secret of the document's holder: it goes into the request body and nowhere else. No session is attached,
 * nothing is cached and nothing is logged. The browser's real address goes along (U-40) so that the API's limits count the
 * browser and not the web server.
 */
import { forwardedIdentityHeaders } from "./client-ip";

const TIMEOUT_MS = 15_000;

/** The shape of a token; anything else cannot be one, and gets the API's answer for an unknown one without asking. */
const TOKEN = /^[A-Za-z0-9_-]{22}$/;

const STATUSES = ["VALID", "SUPERSEDED", "REVOKED", "VOIDED", "UNKNOWN"] as const;
const TYPES = ["REPORT_CARD", "TRANSCRIPT", "RECEIPT"] as const;

export type VerificationStatus = (typeof STATUSES)[number];
export type DocumentType = (typeof TYPES)[number];

/** What the page shows. Holds nothing of the token. */
export type VerificationOutcome =
  | {
      kind: "answer";
      status: VerificationStatus;
      documentType?: DocumentType;
      schoolName?: string;
      issuedOn?: string;
      /** A fee receipt only: its number, and its amount in minor units of `currencyCode`. */
      receiptNumber?: string;
      amountMinor?: number;
      currencyCode?: string;
    }
  | { kind: "limited"; message?: string; retryAfter?: number }
  | { kind: "unavailable" };

function text(value: unknown): string | undefined {
  return typeof value === "string" && value !== "" ? value : undefined;
}

/** Only the fields of the public answer are taken over; a status that is not one of the four is no answer. */
export function readAnswer(body: unknown): VerificationOutcome {
  const raw = (typeof body === "object" && body !== null ? body : {}) as Record<string, unknown>;
  const status = STATUSES.find((s) => s === raw.status);
  if (!status) return { kind: "unavailable" };
  return {
    kind: "answer",
    status,
    documentType: TYPES.find((t) => t === raw.documentType),
    schoolName: text(raw.schoolName),
    issuedOn: text(raw.issuedOn),
    receiptNumber: text(raw.receiptNumber),
    amountMinor: Number.isSafeInteger(raw.amountMinor) ? (raw.amountMinor as number) : undefined,
    currencyCode: typeof raw.currencyCode === "string" && /^[A-Z]{3}$/.test(raw.currencyCode) ? raw.currencyCode : undefined,
  };
}

export async function verifyDocument(
  token: string,
  from: { apiOrigin: string; locale: string; headers: Headers },
): Promise<VerificationOutcome> {
  if (!TOKEN.test(token)) return { kind: "answer", status: "UNKNOWN" };
  try {
    const response = await fetch(`${from.apiOrigin}/api/v1/documents/verify`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        accept: "application/json, application/problem+json",
        "accept-language": from.locale,
        ...forwardedIdentityHeaders(from.headers),
      },
      body: JSON.stringify({ token }),
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    const body: unknown = await response.json().catch(() => null);
    if (response.status === 429) {
      const retryAfter = Number(response.headers.get("retry-after") ?? "");
      return {
        kind: "limited",
        message: text((body as { detail?: unknown } | null)?.detail),
        retryAfter: Number.isFinite(retryAfter) && retryAfter > 0 ? Math.ceil(retryAfter) : undefined,
      };
    }
    return response.ok ? readAnswer(body) : { kind: "unavailable" };
  } catch {
    return { kind: "unavailable" };
  }
}
