import { describe, expect, it } from "vitest";

import { destinationText, otpRequestBody, otpVerifyBody, type OtpDestination } from "./otp-destination";

const phone: OtpDestination = { method: "phone", phone: "+251911234567", country: "ET" };
const email: OtpDestination = { method: "email", email: "parent@example.org" };

describe("sign-in code destinations", () => {
  it("asks for a code with exactly one of phone or email", () => {
    expect(otpRequestBody(phone)).toEqual({ phone: "+251911234567", country: "ET" });
    expect(otpRequestBody(email)).toEqual({ email: "parent@example.org" });
  });

  it("verifies against the same destination", () => {
    expect(otpVerifyBody(phone, "123456")).toEqual({ phone: "+251911234567", code: "123456" });
    expect(otpVerifyBody(email, "123456")).toEqual({ email: "parent@example.org", code: "123456" });
  });

  it("names the destination the person typed", () => {
    expect(destinationText(phone)).toBe("+251911234567");
    expect(destinationText(email)).toBe("parent@example.org");
  });
});
