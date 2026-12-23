import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const session = vi.hoisted(() => ({
  setSessionCookies: vi.fn(async () => undefined),
  clearChallengeCookie: vi.fn(async () => undefined),
  getChallengeCookie: vi.fn(async (): Promise<string | null> => "CHALLENGE-TOKEN-0123456789abcdefghijklmnopq"),
  deviceIdForSignIn: vi.fn(async () => "DEVICE-ID-0123456789abcdef"),
}));
vi.mock("server-only", () => ({}));
vi.mock("@/lib/server/session", () => session);

import { POST } from "./route";

const URL_ = "http://localhost:3100/api/auth/mfa/verify";
const TOKENS = { accessToken: "ACCESS.JWT.TOKEN", accessTokenExpiresIn: 900, refreshToken: "REFRESH-TOKEN-VALUE", refreshTokenExpiresIn: 2_592_000, tokenType: "Bearer" };

function request(body: unknown, headers: Record<string, string> = { origin: "http://localhost:3100" }) {
  return new Request(URL_, { method: "POST", headers: { "content-type": "application/json", ...headers }, body: JSON.stringify(body) });
}

const problem = (status: number, code: string, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify({ type: "about:blank", title: "Problem", status, code, detail: "x" }), {
    status,
    headers: { "content-type": "application/problem+json", ...headers },
  });

const fetchMock = vi.fn<typeof fetch>();

beforeEach(() => {
  vi.stubGlobal("fetch", fetchMock);
  fetchMock.mockReset();
  Object.values(session).forEach((fn) => fn.mockClear());
});
afterEach(() => vi.unstubAllGlobals());

describe("POST /api/auth/mfa/verify", () => {
  it("refuses another origin and input that cannot be a code, without calling the API", async () => {
    expect((await POST(request({ code: "123456" }, { origin: "https://evil.example" }))).status).toBe(403);
    for (const body of [{}, { code: "12345" }, { code: 123456 }, { code: "abcde-fghj" }, ["123456"], { code: "x".repeat(300) }]) {
      expect((await POST(request(body))).status).toBe(400);
    }
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("sends the challenge from the cookie with the code and the device id, then sets the session and clears the challenge", async () => {
    fetchMock.mockResolvedValueOnce(Response.json(TOKENS));
    const response = await POST(request({ code: "ABCDE FGHJK" }));
    expect(response.status).toBe(200);
    expect(await response.json()).toEqual({ ok: true });
    const [url, init] = fetchMock.mock.calls[0]!;
    expect(String(url)).toMatch(/\/api\/v1\/auth\/mfa\/verify$/);
    expect(JSON.parse(String(init?.body))).toEqual({ challengeToken: "CHALLENGE-TOKEN-0123456789abcdefghijklmnopq", code: "abcde-fghjk" });
    const sent = new Headers(init?.headers);
    expect(sent.get("x-school-device")).toBe("DEVICE-ID-0123456789abcdef");
    expect(sent.get("authorization")).toBeNull();
    expect(sent.get("idempotency-key")).toBeNull();
    expect(session.setSessionCookies).toHaveBeenCalledOnce();
    expect(session.clearChallengeCookie).toHaveBeenCalledOnce();
  });

  it("keeps the challenge after a wrong code, clears it when the API says it is over, and asks to sign in again without one", async () => {
    fetchMock.mockResolvedValueOnce(problem(400, "mfa.invalid_code"));
    expect((await POST(request({ code: "123456" }))).status).toBe(400);
    expect(session.clearChallengeCookie).not.toHaveBeenCalled();

    fetchMock.mockResolvedValueOnce(problem(400, "mfa.challenge_invalid"));
    const over = await POST(request({ code: "123456" }));
    expect(await over.json()).toMatchObject({ code: "mfa.challenge_invalid" });
    expect(session.clearChallengeCookie).toHaveBeenCalledOnce();

    session.getChallengeCookie.mockResolvedValueOnce(null);
    const none = await POST(request({ code: "123456" }));
    expect(none.status).toBe(400);
    expect(await none.json()).toMatchObject({ code: "mfa.challenge_invalid" });
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(session.setSessionCookies).not.toHaveBeenCalled();
  });

  it("relays the rate limit with its Retry-After", async () => {
    fetchMock.mockResolvedValueOnce(problem(429, "auth.rate_limited", { "retry-after": "60" }));
    const response = await POST(request({ code: "123456" }));
    expect(response.status).toBe(429);
    expect(response.headers.get("retry-after")).toBe("60");
  });
});
