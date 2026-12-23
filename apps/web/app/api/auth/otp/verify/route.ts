import { guardOrigin, localeFromRequest, problemResponse } from "@/lib/server/responses";
import { parseDestination, postAuth } from "@/lib/server/auth-upstream";
import { deviceIdForSignIn } from "@/lib/server/session";
import { finishFirstFactor } from "@/lib/server/sign-in-result";

/**
 * Exchanges a code for a session. The tokens go into httpOnly cookies and never
 * into the response body: the browser only learns `{ ok: true }`. An account with a
 * second factor (U-51) gets `{ secondFactor: true }` instead, with the challenge in an
 * httpOnly cookie (`finishFirstFactor`), and finishes at `/api/auth/mfa/verify`.
 */
export async function POST(request: Request) {
  const denied = guardOrigin(request);
  if (denied) return denied;

  const input: unknown = await request.json().catch(() => null);
  const destination = parseDestination(input);
  const code =
    typeof input === "object" && input !== null ? (input as { code?: unknown }).code : undefined;
  if (!destination || typeof code !== "string" || !/^\d{6}$/.test(code.trim())) {
    return problemResponse(request, "bff_bad_request", 400);
  }

  const upstream = await postAuth(
    "otp/verify",
    { ...destination, code: code.trim() },
    localeFromRequest(request),
    request,
    await deviceIdForSignIn(),
  );
  if (!upstream) return problemResponse(request, "bff_upstream_unavailable", 502);
  return finishFirstFactor(request, upstream);
}
