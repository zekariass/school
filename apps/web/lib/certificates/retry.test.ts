import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { mayRetry } from "./retry";

const problem = (status: number) => new ApiRequestError(status, { status, detail: "x" } as never);

describe("mayRetry", () => {
  it("offers a retry for network failures, server errors, timeouts and rate limits", () => {
    expect(mayRetry(new TypeError("Failed to fetch"))).toBe(true);
    expect(mayRetry(new ApiRequestError(undefined))).toBe(true);
    for (const status of [500, 502, 503, 408, 429]) expect(mayRetry(problem(status))).toBe(true);
  });

  it("never for a refusal or a missing certificate", () => {
    for (const status of [400, 401, 403, 404, 409]) expect(mayRetry(problem(status))).toBe(false);
  });
});
