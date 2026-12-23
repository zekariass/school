import "server-only";
import { relay } from "./auth-upstream";
import { problemResponse } from "./responses";
import { setChallengeCookie, setSessionCookies } from "./session";
import { challengeFromResponse, tokensFromResponse } from "./session-core";

/**
 * What a correct first factor (a code or a password) leads to, as the browser learns it (U-51):
 * - 200 with tokens: they go into the httpOnly session cookies and the browser gets `{ ok: true }`;
 * - 202 (the account has a second factor): the challenge token goes into its own httpOnly cookie for as long as the API keeps it,
 *   and the browser gets `{ secondFactor: true, expiresIn }` and asks for the code (`POST /api/auth/mfa/verify`);
 * - anything else is the API's answer, relayed.
 * Neither a token nor a challenge ever reaches the browser's JavaScript.
 */
export async function finishFirstFactor(request: Request, upstream: Response): Promise<Response> {
  if (upstream.status === 202) {
    const challenge = challengeFromResponse(await upstream.json().catch(() => null));
    if (!challenge) return problemResponse(request, "bff_upstream_unavailable", 502);
    await setChallengeCookie(challenge);
    return Response.json({ secondFactor: true, expiresIn: challenge.expiresIn }, { headers: { "cache-control": "no-store" } });
  }
  if (!upstream.ok) return relay(upstream);
  const tokens = tokensFromResponse(await upstream.json().catch(() => null));
  if (!tokens) return problemResponse(request, "bff_upstream_unavailable", 502);
  await setSessionCookies(tokens);
  return Response.json({ ok: true }, { headers: { "cache-control": "no-store" } });
}
