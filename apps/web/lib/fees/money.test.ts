import { describe, expect, it } from "vitest";
import { bpsToPercent, currencyDigits, formatMoney, formatPercent, minorToInput, parseMoney, percentToBps } from "./money";

// The codes below are test data: the code under test never names a currency.
const TWO = "USD";
const ZERO = "JPY";
const THREE = "KWD";

describe("currencyDigits", () => {
  it("reads the decimals from the currency code", () => {
    expect(currencyDigits(TWO)).toBe(2);
    expect(currencyDigits(ZERO)).toBe(0);
    expect(currencyDigits(THREE)).toBe(3);
  });

  it("falls back to two for a code Intl does not know", () => {
    expect(currencyDigits("not a code")).toBe(2);
  });
});

describe("formatMoney", () => {
  it("shows minor units in the currency's own decimals", () => {
    expect(formatMoney(125_050, TWO, "en")).toBe("$1,250.50");
    expect(formatMoney(1250, ZERO, "en")).toContain("1,250");
    expect(formatMoney(1250, THREE, "en")).toContain("1.250");
  });

  it("follows the viewer's language", () => {
    expect(formatMoney(125_050, TWO, "de")).toContain("1.250,50");
  });

  it("never fails on an unknown code", () => {
    expect(formatMoney(1234, "nope!", "en")).toBe("12.34 nope!");
  });
});

describe("parseMoney", () => {
  it("reads decimals and groups in either style", () => {
    expect(parseMoney("1250", TWO)).toBe(125_000);
    expect(parseMoney("1250.5", TWO)).toBe(125_050);
    expect(parseMoney("1250,50", TWO)).toBe(125_050);
    expect(parseMoney("1,250.50", TWO)).toBe(125_050);
    expect(parseMoney("1.250,50", TWO)).toBe(125_050);
    expect(parseMoney("1 250", TWO)).toBe(125_000);
    expect(parseMoney("1,250", TWO)).toBe(125_000);
    expect(parseMoney("1,250,000", TWO)).toBe(125_000_000);
    expect(parseMoney("0.05", TWO)).toBe(5);
    expect(parseMoney(".5", TWO)).toBe(50);
  });

  it("respects the currency's decimals", () => {
    expect(parseMoney("1250", ZERO)).toBe(1250);
    expect(parseMoney("1,250", ZERO)).toBe(1250);
    expect(parseMoney("12.5", ZERO)).toBeNull();
    expect(parseMoney("1.250", THREE)).toBe(1250);
    expect(parseMoney("1.2505", THREE)).toBeNull();
  });

  it("refuses what is not a non-negative amount", () => {
    for (const bad of ["", "  ", "abc", "-5", "1e3", "1,2345", "12.3456", "1.2.3,4,5", "9999999999999999999"]) {
      expect(parseMoney(bad, TWO), bad).toBeNull();
    }
  });
});

describe("minorToInput", () => {
  it("is the inverse of parseMoney", () => {
    for (const minor of [0, 5, 50, 100, 125_050, 99_999_999]) {
      expect(parseMoney(minorToInput(minor, TWO), TWO)).toBe(minor);
    }
    expect(minorToInput(5, TWO)).toBe("0.05");
    expect(minorToInput(1250, ZERO)).toBe("1250");
    expect(minorToInput(1250, THREE)).toBe("1.250");
  });
});

describe("percent and basis points", () => {
  it("round-trips with at most two decimals", () => {
    expect(percentToBps("12.5")).toBe(1250);
    expect(percentToBps("33,33")).toBe(3333);
    expect(percentToBps("100")).toBe(10_000);
    expect(percentToBps("0")).toBe(0);
    expect(bpsToPercent(1250)).toBe("12.5");
    expect(bpsToPercent(3333)).toBe("33.33");
    expect(bpsToPercent(10_000)).toBe("100");
    expect(bpsToPercent(5)).toBe("0.05");
  });

  it("refuses more than 100, negatives and three decimals", () => {
    for (const bad of ["100.01", "-1", "1.234", "", "x", "1e2"]) expect(percentToBps(bad), bad).toBeNull();
  });

  it("formats a share for the viewer", () => {
    expect(formatPercent(2500, "en")).toBe("25%");
    expect(formatPercent(3333, "en")).toBe("33.33%");
  });
});

describe("decimals given by the reference data", () => {
  it("replace the code's own decimals in parsing, input values and display", () => {
    expect(parseMoney("12.34", TWO, 3)).toBe(12340);
    expect(parseMoney("12.3456", TWO)).toBeNull();
    expect(parseMoney("12.345", TWO, 3)).toBe(12345);
    expect(parseMoney("12.5", TWO, 0)).toBeNull();
    expect(minorToInput(12345, TWO, 3)).toBe("12.345");
    expect(formatMoney(12345, TWO, "en", 3)).toBe("$12.345");
    expect(formatMoney(1250, TWO, "en")).toBe("$12.50");
  });
});
