import { describe, expect, it } from "vitest";
import { averageText, draftProblem, editBody, filledStars, gradeOf, isRating, replyProblem, reviewControl } from "./rules";
import type { OwnReview } from "./types";

const own = (over: Partial<OwnReview> = {}): OwnReview => ({ id: "r1", rating: 4, text: "Patient", status: "PUBLISHED", canEdit: true, canWithdraw: true, ...over }) as OwnReview;

describe("a rating", () => {
  it("is a whole number from 1 to 5", () => {
    expect([0, 1, 3, 5, 6, 2.5, NaN].map(isRating)).toEqual([false, true, true, true, false, false, false]);
  });

  it("shows one decimal in the person's number style and never goes past 5", () => {
    expect(averageText(4.5, "en")).toBe("4.5");
    expect(averageText(4, "en")).toBe("4.0");
    expect(averageText(5.2, "en")).toBe("5.0");
    expect(averageText(undefined, "en")).toBe("");
  });

  it("fills whole stars only", () => {
    expect([undefined, 1, 2.4, 2.5, 4.6, 5].map(filledStars)).toEqual([0, 1, 2, 3, 5, 5]);
  });
});

describe("the draft of a review", () => {
  it("needs a rating and at most 1,000 characters (counted as people count them)", () => {
    expect(draftProblem(undefined, "")).toBe("rating");
    expect(draftProblem(4, "")).toBeNull();
    expect(draftProblem(4, "é".repeat(1000))).toBeNull();
    expect(draftProblem(4, "x".repeat(1001))).toBe("tooLong");
    expect(draftProblem(4, "😀".repeat(1000))).toBeNull();
  });

  it("asks for a reply to be 1 to 1,000 characters", () => {
    expect(replyProblem("  ")).toBe("empty");
    expect(replyProblem("Thank you")).toBeNull();
    expect(replyProblem("y".repeat(1001))).toBe("tooLong");
  });

  it("sends only what changed in an edit (and nothing when nothing did)", () => {
    expect(editBody(own(), 4, "Patient")).toBeNull();
    expect(editBody(own(), 5, "Patient")).toEqual({ rating: 5 });
    expect(editBody(own(), 4, " Very patient ")).toEqual({ text: "Very patient" });
    expect(editBody(own(), 4, "   ")).toEqual({ clearText: true });
    expect(editBody(own({ text: undefined }), 3, "")).toEqual({ rating: 3 });
  });
});

describe("what the family may do with a review, from the API's state alone", () => {
  it("offers nothing without a state (reviews off), Rate with canReview and the own review when there is one", () => {
    expect(reviewControl(undefined)).toBe("none");
    expect(reviewControl({ canReview: false })).toBe("none");
    expect(reviewControl({ canReview: true })).toBe("write");
    expect(reviewControl({ canReview: false, review: own() })).toBe("own");
  });
});

describe("the learner's grade as a review shows it", () => {
  it("prefers the school's own label, then the level's name in the language, then any", () => {
    expect(gradeOf({ gradeLabel: "Grade 6" }, "am")).toBe("Grade 6");
    expect(gradeOf({ grade: { en: "Grade 6", am: "ክፍል 6" } }, "am")).toBe("ክፍል 6");
    expect(gradeOf({ grade: { en: "Grade 6" } }, "am")).toBe("Grade 6");
    expect(gradeOf({ grade: { sw: "Darasa 6" } }, "am")).toBe("Darasa 6");
    expect(gradeOf({}, "en")).toBe("");
  });
});
