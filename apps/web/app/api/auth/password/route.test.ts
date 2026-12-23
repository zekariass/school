import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const { setSessionCookies, setChallengeCookie } = vi.hoisted(() => ({
  setSessionCookies: vi.fn(async () => undefined),
  setChallengeCookie: vi.fn(async () => undefined),
}));
vi.mock("server-only", () => ({}));
vi.mock("@/lib/server/session", () => ({ setSessionCookies, setChallengeCookie, deviceIdForSignIn: async () => "DEVICE-ID-0123456789abcdef" }));

import { POST } from "./route";

const URL_ = "http://localhost:3100/api/auth/password";
const SECRET = "Blue-giraffe-42-river";
const TOKENS = { accessToken: "ACCESS.JWT.TOKEN", accessTokenExpiresIn: 900, refreshToken: "REFRESH-TOKEN-VALUE", refreshTokenExpiresIn: 2_592_000, tokenType: "Bearer" };

function request(body: unknown, headers: Record<string, string> = { origin: "http://localhost:3100" }, raw?: string) {
  return new Request(URL_, {
    method: "POST",
    headers: { "content-type": "application/json", ...headers },
    body: raw ?? JSON.stringify(body),
  });
}

const problem = (status: number, code: string, detail: string, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify({ type: "about:blank", title: "Problem", status, code, detail }), {
    status,
    headers: { "content-type": "application/problem+json", ...headers },
  });

const fetchMock = vi.fn<typeof fetch>();

beforeEach(() => {
  vi.stubGlobal("fetch", fetchMock);
  fetchMock.mockReset();
  setSessionCookies.mockClear();
  setChallengeCookie.mockClear();
});
afterEach(() => vi.unstubAllGlobals());

describe("POST /api/auth/password", () => {
  it("refuses a request from another origin, or with no origin, before anything else happens", async () => {
    expect((await POST(request({ identifier: "abebe.k", password: SECRET }, { origin: "https://evil.example" }))).status).toBe(403);
    expect((await POST(request({ identifier: "abebe.k", password: SECRET }, {}))).status).toBe(403);
    expect(fetchMock).not.toHaveBeenCalled();
    expect(setSessionCookies).not.toHaveBeenCalled();
  });

  it("rejects bad input with a 400 and never calls the API", async () => {
    const bodies: Array<[unknown, string?]> = [
      [{}],
      [{ identifier: "abebe.k" }],
      [{ password: SECRET }],
      [{ identifier: "   ", password: SECRET }],
      [{ identifier: "abebe.k", password: "" }],
      [{ identifier: 42, password: SECRET }],
      [{ identifier: "abebe.k", password: ["x"] }],
      [{ identifier: "a".repeat(255), password: SECRET }],
      [{ identifier: "abebe.k", password: "p".repeat(129) }],
      [null, "not json"],
      [null, ""],
      [["abebe.k", SECRET]],
      [{ identifier: "abebe.k", password: "x".repeat(5000) }],
    ];
    for (const [body, raw] of bodies) {
      const response = await POST(request(body, undefined, raw));
      expect(response.status).toBe(400);
      expect(response.headers.get("cache-control")).toBe("no-store");
    }
    expect(fetchMock).not.toHaveBeenCalled();
    expect(setSessionCookies).not.toHaveBeenCalled();
  });

  it("forwards only { identifier, password, country }, with no session, cookie or idempotency key", async () => {
    fetchMock.mockResolvedValueOnce(Response.json(TOKENS));
    await POST(
      request(
        { identifier: "  abebe.k ", password: ` ${SECRET} `, country: "KE", role: "PLATFORM_ADMIN", accessToken: "stolen" },
        { origin: "http://localhost:3100", cookie: "sch_at=abc", authorization: "Bearer abc", "idempotency-key": "k-1", "x-forwarded-for": "1.2.3.4" },
      ),
    );
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0]!;
    expect(String(url)).toMatch(/\/api\/v1\/auth\/password$/);
    expect(init?.method).toBe("POST");
    // The identifier is trimmed, the password goes exactly as typed.
    expect(JSON.parse(String(init?.body))).toEqual({ identifier: "abebe.k", password: ` ${SECRET} `, country: "KE" });
    const sent = new Headers(init?.headers);
    expect(sent.get("authorization")).toBeNull();
    expect(sent.get("cookie")).toBeNull();
    expect(sent.get("idempotency-key")).toBeNull();
    expect(sent.get("x-forwarded-for")).toBeNull();
  });

  it("drops a country that is not two capital letters", async () => {
    fetchMock.mockResolvedValueOnce(Response.json(TOKENS));
    await POST(request({ identifier: "abebe.k", password: SECRET, country: "Kenya" }));
    expect(JSON.parse(String(fetchMock.mock.calls[0]![1]?.body))).toEqual({ identifier: "abebe.k", password: SECRET });
  });

  it("sets the session cookies and returns only { ok: true }", async () => {
    fetchMock.mockResolvedValueOnce(Response.json(TOKENS));
    const response = await POST(request({ identifier: "abebe.k", password: SECRET }));
    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toBe("no-store");
    expect(setSessionCookies).toHaveBeenCalledWith({
      accessToken: TOKENS.accessToken,
      accessTokenMaxAge: 900,
      refreshToken: TOKENS.refreshToken,
      refreshTokenMaxAge: 2_592_000,
    });
    const text = await response.text();
    expect(JSON.parse(text)).toEqual({ ok: true });
    for (const secret of [TOKENS.accessToken, TOKENS.refreshToken, SECRET]) {
      expect(text).not.toContain(secret);
      expect([...response.headers.values()].join("\n")).not.toContain(secret);
    }
  });

  it("keeps the challenge of an account with a second factor in an httpOnly cookie and tells the browser only to ask for a code", async () => {
    const challenge = "CHALLENGE-TOKEN-0123456789abcdefghijklmnopq";
    fetchMock.mockResolvedValueOnce(Response.json({ challengeToken: challenge, expiresIn: 300, methods: ["TOTP", "RECOVERY_CODE"] }, { status: 202 }));
    const response = await POST(request({ identifier: "abebe.k", password: SECRET }));
    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toBe("no-store");
    const text = await response.text();
    expect(JSON.parse(text)).toEqual({ secondFactor: true, expiresIn: 300 });
    expect(text).not.toContain(challenge);
    expect(setChallengeCookie).toHaveBeenCalledWith({ token: challenge, expiresIn: 300 });
    expect(setSessionCookies).not.toHaveBeenCalled();
    // the browser's device id goes to the API with the sign-in (U-51 new-device notice)
    expect(new Headers(fetchMock.mock.calls[0]![1]?.headers).get("x-school-device")).toBe("DEVICE-ID-0123456789abcdef");
  });

  it("answers 502 and sets nothing when the API's success answer is not a token pair", async () => {
    fetchMock.mockResolvedValueOnce(Response.json({ ok: true }));
    expect((await POST(request({ identifier: "abebe.k", password: SECRET }))).status).toBe(502);
    expect(setSessionCookies).not.toHaveBeenCalled();
  });

  it("relays the API's one generic 400 and signs nobody in", async () => {
    fetchMock.mockResolvedValueOnce(problem(400, "auth.invalid_credentials", "The sign-in details are not right."));
    const response = await POST(request({ identifier: "abebe.k", password: SECRET }));
    expect(response.status).toBe(400);
    expect(await response.json()).toMatchObject({ code: "auth.invalid_credentials" });
    expect(setSessionCookies).not.toHaveBeenCalled();
  });

  it("relays the rate limit with its Retry-After, and drops cookies the API might set", async () => {
    fetchMock.mockResolvedValueOnce(problem(429, "auth.rate_limited", "Too many tries.", { "retry-after": "42", "set-cookie": "evil=1" }));
    const response = await POST(request({ identifier: "abebe.k", password: SECRET }));
    expect(response.status).toBe(429);
    expect(response.headers.get("retry-after")).toBe("42");
    expect(response.headers.get("set-cookie")).toBeNull();
  });

  it("answers 502 when the API cannot be reached", async () => {
    fetchMock.mockRejectedValueOnce(new Error("connect ECONNREFUSED"));
    expect((await POST(request({ identifier: "abebe.k", password: SECRET }))).status).toBe(502);
    expect(setSessionCookies).not.toHaveBeenCalled();
  });

  it("never logs the password", async () => {
    const spies = (["log", "info", "warn", "error", "debug"] as const).map((level) => vi.spyOn(console, level).mockImplementation(() => undefined));
    fetchMock.mockResolvedValueOnce(problem(400, "auth.invalid_credentials", "x"));
    await POST(request({ identifier: "abebe.k", password: SECRET }));
    fetchMock.mockRejectedValueOnce(new Error("down"));
    await POST(request({ identifier: "abebe.k", password: SECRET }));
    for (const spy of spies) {
      expect(JSON.stringify(spy.mock.calls)).not.toContain(SECRET);
      spy.mockRestore();
    }
  });
});
