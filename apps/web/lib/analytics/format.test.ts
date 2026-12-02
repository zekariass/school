import { describe, expect, it } from "vitest";
import { formatCount, formatRatio, formatSeconds } from "./format";

describe("number formatting", () => {
  it("groups counts in the person's language", () => {
    expect(formatCount(12345, "en")).toBe("12,345");
    expect(formatCount(0, "en")).toBe("0");
  });

  it("shows ratios as percentages with a decimal only below ten percent", () => {
    expect(formatRatio(0.8333, "en")).toBe("83%");
    expect(formatRatio(1, "en")).toBe("100%");
    expect(formatRatio(0.034, "en")).toBe("3.4%");
    expect(formatRatio(0, "en")).toBe("0%");
  });

  it("shows seconds as seconds, minutes or hours", () => {
    expect(formatSeconds(0, "en")).toBe("0s");
    expect(formatSeconds(45, "en")).toBe("45s");
    expect(formatSeconds(185, "en")).toBe("3m 5s");
    expect(formatSeconds(180, "en")).toBe("3m");
    expect(formatSeconds(3720, "en")).toBe("1h 2m");
    expect(formatSeconds(undefined, "en")).toBe("–");
    expect(formatSeconds(-1, "en")).toBe("–");
  });
});
