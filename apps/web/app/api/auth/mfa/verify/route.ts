import { parseSecondFactorCode } from "@school/validation/second-factor";
import { postAuth, relay } from "@/lib/server/auth-upstream";
import { guardOrigin, localeFromRequest, problemResponse } from "@/lib/server/responses";
import { clearChallengeCookie, deviceIdForSignIn, getChallengeCookie, setSessionCookies } from "@/lib/server/session";
import { tokensFromResponse } from "@/lib/server/session-core";

/** Bytes a second-factor answer may take: `{ "code": "abcde-fghjk" }` and some spacing. */
const BODY_LIMIT = 256;

/**
 * The second step of a sign-in (U-51): the code of the person's authenticator app or one of their recovery codes, for the challenge
 * the first step left in an httpOnly cookie (`/api/auth/otp/verify`, `/api/auth/password`).
 *
 * - Same-origin requests only (`guardOrigin`); the input is exactly `{ code }` and must look like a code
 *   (`parseSecondFactorCode`), anything else is a 400 that never reaches the API.
 * - The challenge comes only from the cookie (never from the browser's JavaScript); without one the answer is the API's own
 *   `mfa.challenge_invalid` ("sign in again"), which also clears the cookie when the API says it.
 * - No session and no `Idempotency-Key` go with it; the API's failures (wrong code, 429 with `Retry-After`) are relayed.
 * - On success the tokens go into the httpOnly session cookies, the challenge cookie is cleared and the browser learns `{ ok: true }`.
 *   The code is never logged, stored or put in a URL.
 */
export async function POST(request: Request) {
  const denied = guardOrigin(request);
  if (denied) return denied;

  const declared = Number(request.headers.get("content-length") ?? "0");
  if (Number.isFinite(declared) && declared > BODY_LIMIT) return problemResponse(request, "bff_bad_request", 400);
  const text = await request.text().catch(() => "");
  if (text.length > BODY_LIMIT) return problemResponse(request, "bff_bad_request", 400);
  let body: unknown = null;
  try {
    body = JSON.parse(text);
  } catch {
    body = null;
  }
  const raw = typeof body === "object" && body !== null && !Array.isArray(body) ? (body as { code?: unknown }).code : undefined;
  const code = typeof raw === "string" ? parseSecondFactorCode(raw) : null;
  if (!code) return problemResponse(request, "bff_bad_request", 400);

  const challenge = await getChallengeCookie();
  if (!challenge) return problemResponse(request, "mfa.challenge_invalid", 400);

  const upstream = await postAuth(
    "mfa/verify",
    { challengeToken: challenge, code: code.code },
    localeFromRequest(request),
    request,
    await deviceIdForSignIn(),
  );
  if (!upstream) return problemResponse(request, "bff_upstream_unavailable", 502);
  if (!upstream.ok) {
    const problem: unknown = await upstream.clone().json().catch(() => null);
    if (typeof problem === "object" && problem !== null && (problem as { code?: unknown }).code === "mfa.challenge_invalid") {
      await clearChallengeCookie();
    }
    return relay(upstream);
  }
  const tokens = tokensFromResponse(await upstream.json().catch(() => null));
  if (!tokens) return problemResponse(request, "bff_upstream_unavailable", 502);
  await setSessionCookies(tokens);
  await clearChallengeCookie();
  return Response.json({ ok: true }, { headers: { "cache-control": "no-store" } });
}
