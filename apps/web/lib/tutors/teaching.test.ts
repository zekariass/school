import { describe, expect, it } from "vitest";
import {
  addPlace,
  linkRequests,
  makePrimary,
  neighbourhoodTooLong,
  placesBody,
  placesDraft,
  removePlace,
  settingsDraft,
  settingsPatch,
  settingsProblems,
  slotProblems,
  slotsBody,
  slotsDraft,
  type PlaceDraft,
  type SlotDraft,
} from "./teaching";

const saved = settingsDraft({
  teachesOnline: true,
  teachesInPerson: true,
  serviceRadiusKm: 5,
  ageGroups: ["PRIMARY"],
  rate: { fromMinor: 25000, unit: "HOUR", currencyCode: "KES" },
  acceptingLearners: true,
});

describe("lessons and rate", () => {
  it("reads the saved settings into the form", () => {
    expect(saved).toEqual({ online: true, inPerson: true, radius: "5", ageGroups: ["PRIMARY"], amount: "250.00", unit: "HOUR", accepting: true });
    expect(settingsDraft(undefined).amount).toBe("");
  });

  it("sends nothing when nothing changed and only the changed fields otherwise", () => {
    expect(settingsPatch(saved, saved, "KES")).toEqual({});
    expect(settingsPatch({ ...saved, accepting: false }, saved, "KES")).toEqual({ acceptingLearners: false });
  });

  it("sends all three parts of a rate and clears what was emptied", () => {
    expect(settingsPatch({ ...saved, amount: "300" }, saved, "KES")).toEqual({ rateFromMinor: 30000, rateUnit: "HOUR", currencyCode: "KES" });
    expect(settingsPatch({ ...saved, amount: "" }, saved, "KES")).toEqual({ clearRate: true });
    expect(settingsPatch({ ...saved, radius: "" }, saved, "KES")).toEqual({ clearServiceRadius: true });
    expect(settingsPatch({ ...saved, ageGroups: [] }, saved, "KES")).toEqual({ clearAgeGroups: true });
  });

  it("needs a way of teaching, a whole radius, an amount that parses and a unit", () => {
    expect(settingsProblems({ ...saved, online: false, inPerson: false }, "KES")).toEqual({ delivery: "deliveryRequired" });
    expect(settingsProblems({ ...saved, radius: "201" }, "KES")).toEqual({ radius: "radiusInvalid" });
    expect(settingsProblems({ ...saved, radius: "2.5" }, "KES")).toEqual({ radius: "radiusInvalid" });
    expect(settingsProblems({ ...saved, amount: "x" }, "KES")).toEqual({ amount: "rateInvalid" });
    expect(settingsProblems({ ...saved, amount: "100000000000" }, "KES")).toEqual({ amount: "rateInvalid" });
    expect(settingsProblems({ ...saved, unit: "" }, "KES")).toEqual({ unit: "rateUnitMissing" });
    expect(settingsProblems(saved, "KES")).toEqual({});
  });
});

describe("places", () => {
  const place = (areaId: string, primary = false): PlaceDraft => ({ areaId, label: areaId, neighbourhood: "", primary });

  it("labels a saved place nearest first", () => {
    const draft = placesDraft(
      [{ area: { id: "a", name: { en: "Ward" } }, parents: [{ id: "c", name: { en: "City" } }], neighbourhood: "Old market", primary: true }],
      "en",
    );
    expect(draft).toEqual([{ areaId: "a", label: "Ward, City", neighbourhood: "Old market", primary: true }]);
  });

  it("adds at most five areas, each once, the first as the main one", () => {
    const first = addPlace([], "a", ["City", "Ward"]);
    expect(first.list).toEqual([{ areaId: "a", label: "Ward, City", neighbourhood: "", primary: true }]);
    expect(addPlace(first.list, "a", ["City"]).problem).toBe("duplicate");
    expect(addPlace(["a", "b", "c", "d", "e"].map((id) => place(id)), "f", ["F"]).problem).toBe("tooMany");
  });

  it("always keeps one main place and sends only an area, the main flag and a typed neighbourhood", () => {
    const list = [place("a", true), place("b")];
    expect(removePlace(list, "a")).toEqual([place("b", true)]);
    expect(makePrimary(list, "b").map((p) => p.primary)).toEqual([false, true]);
    expect(placesBody([{ ...place("a", true), neighbourhood: "  " }, { ...place("b"), neighbourhood: " Hill " }])).toEqual([
      { areaId: "a", primary: true },
      { areaId: "b", primary: false, neighbourhood: "Hill" },
    ]);
    expect(neighbourhoodTooLong({ ...place("a"), neighbourhood: "x".repeat(81) })).toBe(true);
  });
});

describe("weekly times", () => {
  const slot = (key: string, day: number, start: string, end: string): SlotDraft => ({ key, day, start, end, timeZone: "Africa/Nairobi", active: true });

  it("reads saved windows and sends them with their explicit zone", () => {
    const draft = slotsDraft([{ id: "s1", dayOfWeek: 2, startTime: "09:00:00", endTime: "11:00:00", timeZone: "Africa/Nairobi", active: false }]);
    expect(slotsBody(draft)).toEqual([{ dayOfWeek: 2, startTime: "09:00", endTime: "11:00", timeZone: "Africa/Nairobi", active: false }]);
  });

  it("finds missing times, an end before the start and an overlap in a day", () => {
    expect(
      slotProblems([slot("a", 1, "09:00", "11:00"), slot("b", 1, "10:30", "12:00"), slot("c", 2, "10:00", "10:00"), slot("d", 3, "", "10:00")]),
    ).toEqual({ b: "overlap", c: "endNotAfterStart", d: "timesRequired" });
    // Touching windows and the same hours on another day are fine.
    expect(slotProblems([slot("a", 1, "09:00", "11:00"), slot("b", 1, "11:00", "12:00"), slot("c", 2, "09:00", "11:00")])).toEqual({});
  });
});

describe("the curriculum link of a subject", () => {
  const offered = () => true;
  const none = { subject: "", from: "", to: "" };
  const full = { subject: "s", from: "l1", to: "l2" };

  it("sends nothing when nothing changed and one request to set a link", () => {
    expect(linkRequests(full, full, offered)).toEqual([]);
    expect(linkRequests(full, none, offered)).toEqual([{ curriculumSubjectId: "s", levelFromId: "l1", levelToId: "l2" }]);
    expect(linkRequests({ subject: "s", from: "", to: "" }, none, offered)).toEqual([{ curriculumSubjectId: "s" }]);
  });

  it("clears the whole link when no subject is chosen", () => {
    expect(linkRequests(none, full, offered)).toEqual([{ clearCurriculum: true }]);
  });

  it("clears first when a level is taken away, because the API keeps what is left out", () => {
    expect(linkRequests({ subject: "s", from: "l1", to: "" }, full, offered)).toEqual([{ clearCurriculum: true }, { curriculumSubjectId: "s", levelFromId: "l1" }]);
  });

  it("does not clear a choice that could not be set again", () => {
    expect(linkRequests({ subject: "s", from: "l1", to: "" }, full, (id) => id !== "s")).toBeNull();
  });
});
