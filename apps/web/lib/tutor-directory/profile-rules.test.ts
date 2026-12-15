import { describe, expect, it } from "vitest";
import { BIO_PREVIEW_CHARS, BIO_PREVIEW_LINES, bioNeedsFold, showsPlaces } from "./profile-rules";

describe("a long bio is folded behind Read more", () => {
  it("leaves a short bio whole, and no bio alone", () => {
    expect(bioNeedsFold(undefined)).toBe(false);
    expect(bioNeedsFold("")).toBe(false);
    expect(bioNeedsFold("I teach maths.")).toBe(false);
    expect(bioNeedsFold("x".repeat(BIO_PREVIEW_CHARS))).toBe(false);
  });

  it("folds a text over the length limit", () => {
    expect(bioNeedsFold("x".repeat(BIO_PREVIEW_CHARS + 1))).toBe(true);
  });

  it("folds a short text with many lines, counting both kinds of line break", () => {
    expect(bioNeedsFold(Array.from({ length: BIO_PREVIEW_LINES }, () => "a").join("\n"))).toBe(false);
    expect(bioNeedsFold(Array.from({ length: BIO_PREVIEW_LINES + 1 }, () => "a").join("\n"))).toBe(true);
    expect(bioNeedsFold(Array.from({ length: BIO_PREVIEW_LINES + 1 }, () => "a").join("\r\n"))).toBe(true);
  });
});

describe("the Places section", () => {
  it("is there when the tutor lists a place", () => {
    expect(showsPlaces({ locations: [{}], teachesInPerson: false, services: [] })).toBe(true);
  });

  it("is there for a tutor who teaches in person or at a home, even with no place listed yet", () => {
    expect(showsPlaces({ locations: [], teachesInPerson: true, services: [] })).toBe(true);
    expect(showsPlaces({ locations: [], teachesInPerson: false, services: [{ deliveryMode: "HOME" }] })).toBe(true);
  });

  it("is left out for a tutor who teaches neither in person nor at home", () => {
    expect(showsPlaces({ locations: [], teachesInPerson: false, services: [{ deliveryMode: "ONLINE" }] })).toBe(false);
    expect(showsPlaces({ locations: undefined, teachesInPerson: undefined, services: undefined })).toBe(false);
  });
});
