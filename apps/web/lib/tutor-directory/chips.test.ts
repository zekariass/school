import { describe, expect, it } from "vitest";
import { chipIds, clearsArea, draftWithout, paramsWithout } from "./chips";
import { EMPTY_FILTERS, type SearchParams } from "./view";

const ID = "5a1f0c52-1111-4222-8333-444455556666";
const full: SearchParams = {
  q: "maths",
  subjectId: ID,
  levelId: ID,
  language: "sw",
  areaId: ID,
  deliveryMode: "HOME",
  teachingType: "INDIVIDUAL",
  duration: 60,
  ageGroup: "PRIMARY",
  minPrice: 1000,
  maxPrice: 5000,
  currencyCode: "KES",
  day: 2,
  timeFrom: "09:00",
  timeTo: "11:00",
  acceptingOnly: true,
};

describe("the chips of a search", () => {
  it("are one per filter that was sent, in the order of the form, and none for an empty search", () => {
    expect(chipIds({})).toEqual([]);
    expect(chipIds(full)).toEqual(["q", "subject", "level", "language", "delivery", "area", "teaching", "length", "age", "price", "day", "time", "accepting"]);
  });

  it("count a price once, whether one end or both were sent, and a time only as a whole window", () => {
    expect(chipIds({ minPrice: 100, currencyCode: "KES" })).toEqual(["price"]);
    expect(chipIds({ maxPrice: 100, currencyCode: "KES" })).toEqual(["price"]);
    expect(chipIds({ timeFrom: "09:00" })).toEqual([]);
  });

  it("take a filter out of the search without touching the others", () => {
    const next = paramsWithout(full, "subject");
    expect(next.subjectId).toBeUndefined();
    expect(next.levelId).toBe(ID);
    // The input is not changed.
    expect(full.subjectId).toBe(ID);
  });

  it("take the currency with the price and both ends of a time window together", () => {
    const noPrice = paramsWithout(full, "price");
    expect([noPrice.minPrice, noPrice.maxPrice, noPrice.currencyCode]).toEqual([undefined, undefined, undefined]);
    const noTime = paramsWithout(full, "time");
    expect([noTime.timeFrom, noTime.timeTo]).toEqual([undefined, undefined]);
  });

  it("take the place with the home choice, because a place only counts for home lessons", () => {
    const next = paramsWithout(full, "delivery");
    expect([next.deliveryMode, next.areaId]).toEqual([undefined, undefined]);
    expect(paramsWithout(full, "area").deliveryMode).toBe("HOME");
    expect(clearsArea("delivery")).toBe(true);
    expect(clearsArea("area")).toBe(true);
    expect(clearsArea("subject")).toBe(false);
  });

  it("clear the same fields of the form, so what is typed matches what was removed", () => {
    const draft = { ...EMPTY_FILTERS, q: "maths", minPrice: "10", maxPrice: "50", timeFrom: "09:00", timeTo: "10:00", deliveryMode: "HOME" as const, areaId: ID, acceptingOnly: true };
    expect(draftWithout(draft, "price")).toMatchObject({ minPrice: "", maxPrice: "", q: "maths" });
    expect(draftWithout(draft, "time")).toMatchObject({ timeFrom: "", timeTo: "" });
    expect(draftWithout(draft, "delivery")).toMatchObject({ deliveryMode: "", areaId: "" });
    expect(draftWithout(draft, "accepting").acceptingOnly).toBe(false);
    expect(draftWithout(draft, "q").q).toBe("");
  });

  it("never leave a chip that cannot be removed: every id has a way out of the search", () => {
    for (const id of chipIds(full)) expect(chipIds(paramsWithout(full, id))).not.toContain(id);
  });
});
