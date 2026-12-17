import { postAuth, relay } from "@/lib/server/auth-upstream";
import { PASSWORD_SIGN_IN_BODY_LIMIT, parsePasswordSignInInput } from "@/lib/server/password-sign-in-input";
import { guardOrigin, localeFromRequest, problemResponse } from "@/lib/server/responses";
import { setSessionCookies } from "@/lib/server/session";
import { tokensFromResponse } from "@/lib/server/session-core";

/**
 * Signs someone in with a password: an older student with the username and password their school set (the school's setting
 * `students.password_login.enabled`), or anyone who set a password of their own, with their e-mail address, phone number or
 * username.
 *
 * - Same-origin requests only (`guardOrigin`).
 * - The input is whitelisted (`parsePasswordSignInInput`): exactly `{ identifier, password, country? }`; anything else is a 400
 *   and never reaches the API.
 * - The call carries no session and no `Idempotency-Key` (a sign-in must never replay an answer).
 * - The API's answer for a failure is relayed as it is: an unknown account, a wrong password, a locked account and a school
 *   that does not allow passwords are all the same 400 `auth.invalid_credentials`; a 429 keeps its `Retry-After`.
 * - On success the tokens go into httpOnly cookies and never into the response body: the browser only learns `{ ok: true }`.
 *   The password is never logged, stored or put in a URL here.
 */
export async function POST(request: Request) {
  const denied = guardOrigin(request);
  if (denied) return denied;

  const declared = Number(request.headers.get("content-length") ?? "0");
  if (Number.isFinite(declared) && declared > PASSWORD_SIGN_IN_BODY_LIMIT) return problemResponse(request, "bff_bad_request", 400);
  const text = await request.text().catch(() => "");
  if (text.length > PASSWORD_SIGN_IN_BODY_LIMIT) return problemResponse(request, "bff_bad_request", 400);
  let body: unknown = null;
  try {
    body = JSON.parse(text);
  } catch {
    body = null;
  }
  const input = parsePasswordSignInInput(body);
  if (!input) return problemResponse(request, "bff_bad_request", 400);

  const upstream = await postAuth("password", input, localeFromRequest(request), request);
  if (!upstream) return problemResponse(request, "bff_upstream_unavailable", 502);
  if (!upstream.ok) return relay(upstream);

  const tokens = tokensFromResponse(await upstream.json().catch(() => null));
  if (!tokens) return problemResponse(request, "bff_upstream_unavailable", 502);
  await setSessionCookies(tokens);
  return Response.json({ ok: true }, { headers: { "cache-control": "no-store" } });
}
