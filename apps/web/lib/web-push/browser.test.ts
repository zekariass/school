import { describe, expect, it } from "vitest";
import {
  browserPushState,
  bytesToUrlBase64,
  describeBrowser,
  openRequestId,
  registrationBody,
  urlBase64ToBytes,
} from "./browser";

describe("browserPushState", () => {
  const base = { serverEnabled: true, supported: true, permission: "default" as const, subscribed: false };
  it("shows nothing while the server has browser push off or has not answered", () => {
    expect(browserPushState({ ...base, serverEnabled: false })).toBe("hidden");
    expect(browserPushState({ ...base, serverEnabled: undefined })).toBe("hidden");
  });
  it("tells a browser that cannot do it", () => {
    expect(browserPushState({ ...base, supported: false })).toBe("unsupported");
  });
  it("tells a blocked site (only the browser's settings can undo it)", () => {
    expect(browserPushState({ ...base, permission: "denied" })).toBe("blocked");
    expect(browserPushState({ ...base, permission: "denied", subscribed: true })).toBe("blocked");
  });
  it("is on only with the permission and a subscription", () => {
    expect(browserPushState({ ...base, permission: "granted", subscribed: true })).toBe("on");
    expect(browserPushState({ ...base, permission: "granted", subscribed: false })).toBe("off");
    expect(browserPushState({ ...base, permission: "default", subscribed: true })).toBe("off");
    expect(browserPushState(base)).toBe("off");
  });
});

describe("base64url", () => {
  it("round-trips the bytes of a VAPID key", () => {
    const key = "BBmB_e8GfENheH0Z4nlMQehWsBfX_KocGme7D5WVz1HlvRSyr1ac0ZwNrvFTPaZfFm5DnL19xVXnVqPh_6fe-8k";
    const bytes = urlBase64ToBytes(key);
    expect(bytes).toHaveLength(65);
    expect(bytes[0]).toBe(4);
    expect(bytesToUrlBase64(bytes)).toBe(key);
  });
  it("encodes without padding or the + and / characters", () => {
    expect(bytesToUrlBase64(new Uint8Array([251, 255, 254]))).toBe("-__-");
    expect(bytesToUrlBase64(new Uint8Array([1]))).toBe("AQ");
  });
});

describe("describeBrowser", () => {
  it.each([
    ["Mozilla/5.0 (X11; Linux x86_64; rv:130.0) Gecko/20100101 Firefox/130.0", "Firefox on Linux"],
    ["Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36", "Chrome on Windows"],
    ["Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36 Edg/129.0.0.0", "Edge on Windows"],
    ["Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15", "Safari on macOS"],
    ["Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1", "Safari on iOS"],
    ["Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36", "Chrome on Android"],
    ["", "Browser"],
  ])("%s", (ua, expected) => {
    expect(describeBrowser(ua)).toBe(expected);
  });
  it("keeps nothing else of the user agent", () => {
    expect(describeBrowser("Mozilla/5.0 (X11; Linux x86_64; rv:130.0) Gecko/20100101 Firefox/130.0")).not.toMatch(/130|x86/);
  });
});

describe("registrationBody", () => {
  const extra = { deviceModel: "Firefox on Linux", locale: "en" };
  it("builds the API's request from a subscription", () => {
    expect(registrationBody({ endpoint: "https://push.example/abc", keys: { p256dh: "P", auth: "A" } }, extra)).toEqual({
      platform: "WEB",
      provider: "WEBPUSH",
      token: "https://push.example/abc",
      deviceModel: "Firefox on Linux",
      locale: "en",
      webPush: { p256dh: "P", auth: "A" },
    });
  });
  it("is null when the subscription lacks its endpoint or a key", () => {
    expect(registrationBody({ keys: { p256dh: "P", auth: "A" } }, extra)).toBeNull();
    expect(registrationBody({ endpoint: "https://push.example/abc", keys: { p256dh: "P" } }, extra)).toBeNull();
    expect(registrationBody({ endpoint: "https://push.example/abc" }, extra)).toBeNull();
  });
});

describe("openRequestId", () => {
  it("accepts a UUID only", () => {
    expect(openRequestId("3f2b8c1e-5d4a-4e0b-9a7c-1b2d3e4f5a6b")).toBe("3f2b8c1e-5d4a-4e0b-9a7c-1b2d3e4f5a6b");
    expect(openRequestId("../../etc")).toBeNull();
    expect(openRequestId("")).toBeNull();
    expect(openRequestId(null)).toBeNull();
  });
});
