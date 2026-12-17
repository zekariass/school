import { describe, expect, it } from "vitest";
import { planPdfFileName } from "./print";

describe("the file of a printed plan", () => {
  it("is named after the plan's id and nothing else", () => {
    expect(planPdfFileName("0b9c5d1e-7f3a-4c2b-9e11-aa00bb11cc22")).toBe("lesson-plan-0b9c5d1e-7f3a-4c2b-9e11-aa00bb11cc22.pdf");
  });
  it("cannot carry a path or a title, whatever it is given", () => {
    expect(planPdfFileName("../Fractions: 5A/x y.pdf")).toBe("lesson-plan-Fractions5Axypdf.pdf");
  });
});
