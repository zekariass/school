import { describe, expect, it } from "vitest";
import {
  IP_HEADER,
  MIN_SECRET_LENGTH,
  SECRET_HEADER,
  clientIpFrom,
  forwardedIdentityHeaders,
  forwardingConfig,
  isIpLiteral,
  type ForwardingConfig,
} from "./client-ip";
import { buildUpstreamHeaders } from "../bff";

const SECRET = "s".repeat(MIN_SECRET_LENGTH - 8) + "Xy7Qp2Zr";

function config(overrides: Partial<ForwardingConfig> = {}): ForwardingConfig {
  return { secret: SECRET, trustProxy: true, header: "x-forwarded-for", ...overrides };
}

describe("forwardingConfig", () => {
  it("is off without a secret, with a blank one and with one that is too short", () => {
    expect(forwardingConfig({})).toBeNull();
    expect(forwardingConfig({ SCHOOL_WEB_FORWARDED_IP_SECRET: "   " })).toBeNull();
    expect(forwardingConfig({ SCHOOL_WEB_FORWARDED_IP_SECRET: "x".repeat(MIN_SECRET_LENGTH - 1), SCHOOL_WEB_TRUST_PROXY: "true" })).toBeNull();
  });

  it("trusts the proxy only when SCHOOL_WEB_TRUST_PROXY is exactly true, and reads x-forwarded-for by default", () => {
    expect(forwardingConfig({ SCHOOL_WEB_FORWARDED_IP_SECRET: SECRET })).toEqual({ secret: SECRET, trustProxy: false, header: "x-forwarded-for" });
    for (const off of ["false", "1", "yes", "", "TRUE-ish"]) {
      expect(forwardingConfig({ SCHOOL_WEB_FORWARDED_IP_SECRET: SECRET, SCHOOL_WEB_TRUST_PROXY: off })?.trustProxy).toBe(false);
    }
    expect(forwardingConfig({ SCHOOL_WEB_FORWARDED_IP_SECRET: SECRET, SCHOOL_WEB_TRUST_PROXY: " TRUE " })?.trustProxy).toBe(true);
  });

  it("takes the header name from SCHOOL_WEB_CLIENT_IP_HEADER (lower-cased) and ignores a value that is not a header name", () => {
    expect(forwardingConfig({ SCHOOL_WEB_FORWARDED_IP_SECRET: SECRET, SCHOOL_WEB_CLIENT_IP_HEADER: "CF-Connecting-IP" })?.header).toBe("cf-connecting-ip");
    expect(forwardingConfig({ SCHOOL_WEB_FORWARDED_IP_SECRET: SECRET, SCHOOL_WEB_CLIENT_IP_HEADER: "bad header\r\nx: y" })?.header).toBe("x-forwarded-for");
  });
});

describe("isIpLiteral", () => {
  it.each(["203.0.113.7", "0.0.0.0", "2001:db8::1", "::1", "2001:0db8:0000:0000:0000:0000:0000:0001", "::ffff:203.0.113.7"])("accepts %s", (value) => {
    expect(isIpLiteral(value)).toBe(true);
  });

  it.each([
    "",
    "999.1.1.1",
    "1.2.3",
    "01.2.3.4",
    "1.2.3.4:80",
    "[2001:db8::1]",
    "2001:db8::1%eth0",
    "2001:db8::1/64",
    "example.org",
    "localhost",
    "unknown",
    "1.2.3.4, 5.6.7.8",
    "2001:db8:::1",
    "::g",
    "1.2.3.4\r\nx-evil: 1",
  ])("rejects %j", (value) => {
    expect(isIpLiteral(value)).toBe(false);
  });
});

describe("clientIpFrom", () => {
  it("takes the first hop of x-forwarded-for when the proxy is trusted", () => {
    const headers = new Headers({ "x-forwarded-for": "203.0.113.7, 10.0.0.1, 172.18.0.2" });
    expect(clientIpFrom(headers, config())).toBe("203.0.113.7");
    expect(clientIpFrom(new Headers({ "x-forwarded-for": "2001:db8::1" }), config())).toBe("2001:db8::1");
  });

  it("never reads a header when trust is off", () => {
    const headers = new Headers({ "x-forwarded-for": "203.0.113.7", "cf-connecting-ip": "203.0.113.8" });
    expect(clientIpFrom(headers, config({ trustProxy: false }))).toBeNull();
    expect(clientIpFrom(headers, config({ trustProxy: false, header: "cf-connecting-ip" }))).toBeNull();
  });

  it("reads only the configured header (Cloudflare's cf-connecting-ip), not x-forwarded-for", () => {
    const headers = new Headers({ "x-forwarded-for": "198.51.100.1", "cf-connecting-ip": "203.0.113.8" });
    expect(clientIpFrom(headers, config({ header: "cf-connecting-ip" }))).toBe("203.0.113.8");
    expect(clientIpFrom(new Headers({ "x-forwarded-for": "198.51.100.1" }), config({ header: "cf-connecting-ip" }))).toBeNull();
  });

  it("drops a missing, empty or malformed value", () => {
    for (const value of ["", " ", "not-an-ip", "unknown", "203.0.113.7:443", ", 203.0.113.7", "[2001:db8::1]:443", "203.0.113.999"]) {
      expect(clientIpFrom(new Headers({ "x-forwarded-for": value }), config()), JSON.stringify(value)).toBeNull();
    }
    expect(clientIpFrom(new Headers(), config())).toBeNull();
  });
});

describe("forwardedIdentityHeaders", () => {
  it("sends the secret and the address together", () => {
    const out = forwardedIdentityHeaders(new Headers({ "x-forwarded-for": "203.0.113.7" }), config());
    expect(out).toEqual({ [SECRET_HEADER]: SECRET, [IP_HEADER]: "203.0.113.7" });
  });

  it("sends nothing when the scheme is off, the proxy is not trusted or there is no valid address", () => {
    const incoming = new Headers({ "x-forwarded-for": "203.0.113.7" });
    expect(forwardedIdentityHeaders(incoming, null)).toEqual({});
    expect(forwardedIdentityHeaders(incoming, config({ trustProxy: false }))).toEqual({});
    expect(forwardedIdentityHeaders(new Headers(), config())).toEqual({});
    expect(forwardedIdentityHeaders(new Headers({ "x-forwarded-for": "garbage" }), config())).toEqual({});
  });

  it("never copies a browser's own identity headers into what it sends", () => {
    const incoming = new Headers({ "x-forwarded-for": "203.0.113.7", [SECRET_HEADER]: "browser-chosen", [IP_HEADER]: "198.51.100.1" });
    expect(forwardedIdentityHeaders(incoming, config())).toEqual({ [SECRET_HEADER]: SECRET, [IP_HEADER]: "203.0.113.7" });
    // trust off: a browser's X-School-Client-Ip is simply ignored, nothing is sent
    expect(forwardedIdentityHeaders(incoming, config({ trustProxy: false }))).toEqual({});
  });
});

describe("the BFF's upstream headers", () => {
  const browser = new Headers({
    accept: "application/json",
    "x-forwarded-for": "203.0.113.7",
    [SECRET_HEADER]: "browser-chosen-secret",
    [IP_HEADER]: "198.51.100.1",
    cookie: "sch_at=x",
  });

  it("strips X-School-Web-Secret and X-School-Client-Ip from a browser request", () => {
    const out = buildUpstreamHeaders(browser, "token");
    expect(out.has(SECRET_HEADER)).toBe(false);
    expect(out.has(IP_HEADER)).toBe(false);
    expect(out.has("x-forwarded-for")).toBe(false);
  });

  it("carries only what the web server itself vouches for", () => {
    const forwarded = forwardedIdentityHeaders(browser, config());
    const out = buildUpstreamHeaders(browser, "token", forwarded);
    expect(out.get(SECRET_HEADER)).toBe(SECRET);
    expect(out.get(IP_HEADER)).toBe("203.0.113.7");
    expect(out.get("authorization")).toBe("Bearer token");
    expect(out.has("cookie")).toBe(false);
  });

  it("sends no identity headers when the web server vouches for nothing, whatever the browser sent", () => {
    const out = buildUpstreamHeaders(browser, "token", forwardedIdentityHeaders(browser, config({ trustProxy: false })));
    expect(out.has(SECRET_HEADER)).toBe(false);
    expect(out.has(IP_HEADER)).toBe(false);
  });
});
