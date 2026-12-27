/**
 * Where a sign-in code goes, and the two calls to the BFF that carry it. The number or address travels only in the POST
 * body: never in a URL, storage, a query key or a log.
 */
export type OtpMethod = "phone" | "email";

export type OtpDestination =
  /** E.164, with the country the number was entered in, sent again when the code is requested again. */
  | { method: "phone"; phone: string; country: string | undefined }
  | { method: "email"; email: string };

/** What the person reads in "we sent a code to …". */
export function destinationText(destination: OtpDestination): string {
  return destination.method === "email" ? destination.email : destination.phone;
}

export function otpRequestBody(destination: OtpDestination) {
  return destination.method === "email"
    ? { email: destination.email }
    : // The number is E.164 by now; the country is what the person chose or the platform default (D42).
      { phone: destination.phone, country: destination.country };
}

export function otpVerifyBody(destination: OtpDestination, code: string) {
  return destination.method === "email" ? { email: destination.email, code } : { phone: destination.phone, code };
}
