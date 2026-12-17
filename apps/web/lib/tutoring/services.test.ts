import { describe, expect, it } from "vitest";
import { availableDaysOf, bookableServices, cardKinds, groupByLevel, individualServices, lowestPrice, pricesByLength, serviceKind, subjectWithLevels, unavailableReasonOf } from "./services";

describe("kinds of lessons", () => {
  it("names a service by its delivery mode and classroom", () => {
    expect(serviceKind({ deliveryMode: "ONLINE", mediaFormat: "VIDEO" })).toBe("ONLINE_VIDEO");
    expect(serviceKind({ deliveryMode: "ONLINE", mediaFormat: "AUDIO" })).toBe("ONLINE_AUDIO");
    expect(serviceKind({ deliveryMode: "HOME" })).toBe("HOME");
  });

  it("lists the distinct kinds of a card in a fixed order and leaves group classes out", () => {
    expect(
      cardKinds([
        { deliveryMode: "HOME", teachingType: "INDIVIDUAL" },
        { deliveryMode: "ONLINE", mediaFormat: "AUDIO", teachingType: "INDIVIDUAL" },
        { deliveryMode: "ONLINE", mediaFormat: "VIDEO", teachingType: "INDIVIDUAL" },
        { deliveryMode: "ONLINE", mediaFormat: "VIDEO", teachingType: "INDIVIDUAL" },
        { deliveryMode: "ONLINE", mediaFormat: "VIDEO", teachingType: "GROUP" },
      ]),
    ).toEqual(["ONLINE_VIDEO", "ONLINE_AUDIO", "HOME"]);
    expect(cardKinds(undefined)).toEqual([]);
  });

  it("keeps only individual and bookable services where asked", () => {
    const services = [{ teachingType: "INDIVIDUAL" as const, canBook: true }, { teachingType: "GROUP" as const, canBook: true }, { teachingType: "INDIVIDUAL" as const, canBook: false }];
    expect(individualServices(services)).toHaveLength(2);
    expect(bookableServices(services)).toHaveLength(2);
  });
});

describe("prices", () => {
  it("orders the lengths shortest first without dropping any", () => {
    expect(pricesByLength([{ durationMinutes: 60 }, { durationMinutes: 30 }, { durationMinutes: 90 }]).map((p) => p.durationMinutes)).toEqual([30, 60, 90]);
    expect(pricesByLength(undefined)).toEqual([]);
  });

  it("takes the cheapest lesson of one currency and never compares two currencies", () => {
    const services = [
      { prices: [{ durationMinutes: 60, priceMinor: 25000, currencyCode: "KES" }] },
      { prices: [{ durationMinutes: 30, priceMinor: 14000, currencyCode: "KES" }, { durationMinutes: 60, priceMinor: 100, currencyCode: "USD" }] },
    ];
    expect(lowestPrice(services)).toEqual({ durationMinutes: 30, priceMinor: 14000, currencyCode: "KES" });
    expect(lowestPrice([])).toBeUndefined();
    expect(lowestPrice([{ prices: [{ durationMinutes: 60 }] }])).toBeUndefined();
  });
});

describe("subjects grouped by the levels they are taught at", () => {
  const level = (id: string, sequence: number, name: string, versionId = "v1") => ({ id, sequence, name: { en: name }, versionId });
  const curriculum = [level("g7", 7, "Grade 7"), level("g8", 8, "Grade 8"), level("g9", 9, "Grade 9"), level("x1", 8, "Other grade 8", "v2")];
  const maths = { name: "Maths", curriculumSubject: { id: "cs1" }, levelFrom: { id: "g7", sequence: 7, name: { en: "Grade 7" } }, levelTo: { id: "g9", sequence: 9, name: { en: "Grade 9" } } };
  const art = { name: "Art", levelFrom: { id: "g8", sequence: 8, name: { en: "Grade 8" } } };

  it("puts a subject under every level between its first and last in its curriculum version", () => {
    const { groups, withoutLevel } = groupByLevel([maths, art, { name: "Chess" }], curriculum, () => "v1", "en");
    expect(groups.map((g) => [g.name, g.subjects])).toEqual([
      ["Grade 7", ["Maths"]],
      ["Grade 8", ["Maths", "Art"]],
      ["Grade 9", ["Maths"]],
    ]);
    expect(withoutLevel).toEqual(["Chess"]);
  });

  it("falls back to the two ends when the curriculum's levels are not known", () => {
    const { groups } = groupByLevel([maths], undefined, () => undefined, "en");
    expect(groups.map((g) => g.name)).toEqual(["Grade 7", "Grade 9"]);
  });
});

describe("what a card says about subjects, days and why booking is off", () => {
  const range = (from: string, to: string) => `${from} to ${to}`;

  it("writes a subject with its grades as the API gave them", () => {
    expect(subjectWithLevels({ name: "Maths", levelFrom: { name: { en: "Grade 7" } }, levelTo: { name: { en: "Grade 9" } } }, "en", range)).toEqual({ name: "Maths", levels: "Grade 7 to Grade 9" });
    expect(subjectWithLevels({ name: "Art", levelFrom: { name: { en: "Grade 7" } }, levelTo: { name: { en: "Grade 7" } } }, "en", range)).toEqual({ name: "Art", levels: "Grade 7" });
    expect(subjectWithLevels({ name: "Chess" }, "en", range)).toEqual({ name: "Chess", levels: "" });
  });

  it("keeps only real ISO days, sorted and distinct", () => {
    expect(availableDaysOf([5, 1, 1, 9, 0, 3])).toEqual([1, 3, 5]);
    expect(availableDaysOf(undefined)).toEqual([]);
  });

  it("names only the reasons this app has words for", () => {
    expect(unavailableReasonOf({ bookingUnavailableReason: "MARKETPLACE_OFF" })).toBe("MARKETPLACE_OFF");
    expect(unavailableReasonOf({ bookingUnavailableReason: "MINORS_REQUIREMENTS_MISSING" })).toBe("MINORS_REQUIREMENTS_MISSING");
    expect(unavailableReasonOf({ bookingUnavailableReason: "NEW_ONE" as never })).toBeNull();
    expect(unavailableReasonOf({})).toBeNull();
    expect(unavailableReasonOf(undefined)).toBeNull();
  });
});
