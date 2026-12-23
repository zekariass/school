import { afterEach, describe, expect, it, vi } from "vitest";
import { challengeFromResponse, isDeviceId, newDeviceId, secondFactorCookieNames } from "./session-core";
import { currentStepUpPrompt, registerStepUpPrompt, stepUpFetch } from "../step-up";

describe("second-factor cookies (U-51)", () => {
  it("are __Host- cookies when secure, like the session cookies", () => {
    expect(secondFactorCookieNames(true)).toEqual({ challenge: "__Host-sch_mfa", device: "__Host-sch_dev" });
    expect(secondFactorCookieNames(false)).toEqual({ challenge: "sch_mfa", device: "sch_dev" });
  });

  it("reads only a well-formed challenge, with a bounded lifetime", () => {
    const token = "CHALLENGE-TOKEN-0123456789abcdefghijklmnopq";
    expect(challengeFromResponse({ challengeToken: token, expiresIn: 300, methods: ["TOTP"] })).toEqual({ token, expiresIn: 300 });
    expect(challengeFromResponse({ challengeToken: token, expiresIn: 99_999 })).toEqual({ token, expiresIn: 900 });
    for (const bad of [null, {}, { challengeToken: token }, { challengeToken: "short", expiresIn: 300 }, { challengeToken: "a b".repeat(10), expiresIn: 300 }, { challengeToken: token, expiresIn: 0 }]) {
      expect(challengeFromResponse(bad)).toBeNull();
    }
  });

  it("makes random device ids that it accepts back, and refuses anything else", () => {
    const a = newDeviceId();
    const b = newDeviceId();
    expect(a).not.toBe(b);
    expect(isDeviceId(a)).toBe(true);
    expect(a).toMatch(/^[A-Za-z0-9_-]{22}$/);
    for (const bad of [undefined, null, "", "short", "has spaces in it, too long ok?", "x".repeat(65)]) {
      expect(isDeviceId(bad)).toBe(false);
    }
  });
});

describe("stepUpFetch (U-51)", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("asks the registered prompt and repeats a refused request; without one the refusal is returned", async () => {
    const refusal = () =>
      new Response(JSON.stringify({ status: 403, code: "mfa.step_up_required" }), {
        status: 403,
        headers: { "content-type": "application/problem+json" },
      });
    const fetchMock = vi.fn(async () => refusal());
    vi.stubGlobal("fetch", fetchMock);
    expect(currentStepUpPrompt()).toBeNull();
    expect((await stepUpFetch("https://app.test/api/bff/api/v1/x")).status).toBe(403);

    fetchMock.mockImplementationOnce(async () => refusal()).mockImplementationOnce(async () => new Response("ok"));
    const prompt = vi.fn(async () => true);
    const unregister = registerStepUpPrompt(prompt);
    expect((await stepUpFetch("https://app.test/api/bff/api/v1/x")).status).toBe(200);
    expect(prompt).toHaveBeenCalledWith("step_up");
    unregister();
    expect(currentStepUpPrompt()).toBeNull();
  });
});
