import { NextRequest } from "next/server";
import { describe, expect, it, vi } from "vitest";

vi.mock("server-only", () => ({}));
// next-intl's middleware is an ESM build that Node cannot load outside Next.js; stand in for it the way it behaves for a
// page that already has its locale: carry on with the (possibly changed) request headers, or redirect `/` to `/en`.
vi.mock("next-intl/middleware", async () => {
  const { NextResponse } = await import("next/server");
  return {
    default: () => (request: NextRequest) =>
      request.nextUrl.pathname === "/"
        ? NextResponse.redirect(new URL("/en", request.url))
        : NextResponse.next({ request: { headers: new Headers(request.headers) } }),
  };
});

import nextConfig from "./next.config";
import proxy, { config } from "./proxy";
import { HSTS_VALUE, securityHeaderRules } from "./lib/security-headers";

const nonceOf = (policy: string | null) => /'nonce-([^']+)'/.exec(policy ?? "")?.[1];

describe("proxy: the page Content-Security-Policy", () => {
  it("gives a page a policy with a fresh nonce, and hands the same policy to the render through the request", async () => {
    const response = await proxy(new NextRequest("http://localhost:3100/en/sign-in"));
    const policy = response.headers.get("content-security-policy");
    expect(policy).toContain("script-src 'self' 'nonce-");
    expect(policy).toContain("frame-ancestors 'none'");
    // Next.js reads the nonce from the request's CSP header (forwarded as x-middleware-request-*).
    expect(response.headers.get("x-middleware-request-content-security-policy")).toBe(policy);

    const again = await proxy(new NextRequest("http://localhost:3100/en/sign-in"));
    expect(nonceOf(again.headers.get("content-security-policy"))).not.toBe(nonceOf(policy));
  });

  it("puts the policy on redirects too (protected page without a session, locale negotiation)", async () => {
    const signIn = await proxy(new NextRequest("http://localhost:3100/en/platform"));
    expect(signIn.headers.get("location")).toContain("/en/sign-in");
    expect(signIn.headers.get("content-security-policy")).toContain("'nonce-");

    const root = await proxy(new NextRequest("http://localhost:3100/"));
    expect(root.headers.get("content-security-policy")).toContain("'nonce-");
  });

  it("does not run for Route Handlers and static files (they get the static headers below)", () => {
    const matcher = new RegExp(`^${proxyMatcher()}$`);
    expect(matcher.test("/en/sign-in")).toBe(true);
    for (const path of ["/api/bff/api/v1/me", "/api/auth/logout", "/_next/static/chunks/a.js", "/favicon.ico"]) {
      expect(matcher.test(path)).toBe(false);
    }
  });
});

function proxyMatcher(): string {
  return config.matcher[0]!;
}

describe("next.config.ts: headers of every route", () => {
  const byKey = (headers: { key: string; value: string }[]) => Object.fromEntries(headers.map((h) => [h.key, h.value]));

  it("applies the security headers to pages and Route Handlers alike", async () => {
    const rules = await nextConfig.headers!();
    const all = rules.find((r) => r.source === "/:path*");
    expect(all).toBeDefined();
    const headers = byKey(all!.headers);
    expect(headers).toMatchObject({
      "X-Content-Type-Options": "nosniff",
      "Referrer-Policy": "strict-origin-when-cross-origin",
      "X-Frame-Options": "DENY",
      "Cross-Origin-Opener-Policy": "same-origin",
      "Cross-Origin-Resource-Policy": "same-site",
    });
    expect(headers["Permissions-Policy"]).toMatch(/^camera=\(\), microphone=\(\), geolocation=\(\), payment=\(\), usb=\(\)/);
    // The CSP carries a per-request nonce: it is never a static header.
    expect(Object.keys(headers).map((k) => k.toLowerCase())).not.toContain("content-security-policy");
    expect(nextConfig.poweredByHeader).toBe(false);
  });

  it("sends no referrer from the page that carries a document's token, and keeps it out of search", () => {
    const rules = securityHeaderRules(true);
    const verify = rules.find((r) => r.source === "/:locale/verify/:token");
    expect(rules.indexOf(verify!)).toBeGreaterThan(0);
    expect(verify!.headers).toEqual([
      { key: "Referrer-Policy", value: "no-referrer" },
      { key: "X-Robots-Tag", value: "noindex, nofollow" },
    ]);
  });

  it("lets only the class-code sign-in use the camera, and sends HSTS (one year, no preload) in production", () => {
    const rules = securityHeaderRules(true);
    const camera = rules.find((r) => r.source === "/:locale/student-code");
    expect(rules.indexOf(camera!)).toBeGreaterThan(0);
    expect(camera!.headers).toEqual([{ key: "Permissions-Policy", value: expect.stringMatching(/^camera=\(self\), microphone=\(\)/) }]);
    const hsts = rules[0]!.headers.find((h) => h.key === "Strict-Transport-Security");
    // ...and only the online classroom of a lesson may also use the microphone (M46).
    const room = rules.find((r) => r.source === "/:locale/tutoring/classroom/:bookingId");
    expect(rules.indexOf(room!)).toBeGreaterThan(0);
    expect(room!.headers).toEqual([{ key: "Permissions-Policy", value: expect.stringMatching(/^camera=\(self\), microphone=\(self\), geolocation=\(\)/) }]);
    const others = rules.filter((r) => r.headers.some((h) => h.key === "Permissions-Policy" && /microphone=\(self\)/.test(h.value)));
    expect(others.map((r) => r.source)).toEqual(["/:locale/tutoring/classroom/:bookingId"]);
    expect(hsts?.value).toBe(HSTS_VALUE);
    expect(HSTS_VALUE).toBe("max-age=31536000; includeSubDomains");
    expect(securityHeaderRules(false)[0]!.headers.some((h) => h.key === "Strict-Transport-Security")).toBe(false);
  });
});
