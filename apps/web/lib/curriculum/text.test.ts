import { describe, expect, it } from "vitest";
import { compactTexts, languagesOf, objectiveLine, parseWholeNumber, pickText, textsProblem } from "./text";

describe("pickText", () => {
  const map = { en: "Fractions", am: "ክፍልፋዮች", fr: "Fractions (fr)" };

  it("takes the viewer's language, then its base language, then English, then the first the API sent", () => {
    expect(pickText(map, "am")).toBe("ክፍልፋዮች");
    expect(pickText(map, "fr-CA")).toBe("Fractions (fr)");
    expect(pickText({ en: "E", am: "A" }, "de")).toBe("E");
    expect(pickText({ am: "A" }, "de")).toBe("A");
    expect(pickText(undefined, "en")).toBe("");
  });
});

describe("texts", () => {
  it("lists the languages the maps have, once, in order", () => {
    expect(languagesOf({ en: "a", am: "b" }, undefined, { am: "c", fr: "d" })).toEqual(["en", "am", "fr"]);
  });

  it("sends trimmed text and leaves empty languages out", () => {
    expect(compactTexts({ en: " Fractions ", am: "   ", fr: "" })).toEqual({ en: "Fractions" });
  });

  it("wants one language with text and none too long", () => {
    expect(textsProblem({ en: "", am: " " }, 200)).toBe("required");
    expect(textsProblem({ en: "ok" }, 200)).toBeNull();
    expect(textsProblem({ en: "x".repeat(201) }, 200)).toBe("tooLong");
    // counted in characters, not code units
    expect(textsProblem({ en: "😀".repeat(200) }, 200)).toBeNull();
  });

  it("splits an objective into its code and its text", () => {
    expect(objectiveLine({ code: "4.2.1", description: { en: "Add fractions" } }, "en")).toEqual({ code: "4.2.1", text: "Add fractions" });
    expect(objectiveLine({ description: { en: "No code" } }, "en")).toEqual({ code: "", text: "No code" });
  });

  it("reads a whole number from a field", () => {
    expect(parseWholeNumber("")).toBeUndefined();
    expect(parseWholeNumber(" 12 ")).toBe(12);
    expect(parseWholeNumber("1.5")).toBeNaN();
    expect(parseWholeNumber("abc")).toBeNaN();
  });
});
