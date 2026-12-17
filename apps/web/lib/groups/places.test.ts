import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import {
  canPublishHome,
  deliveryOf,
  homeAreaOptions,
  homePriceLine,
  isHomeClass,
  knownPlaceReason,
  knownPlaceStatus,
  placeActions,
  placeCounts,
  placeHref,
  placeProblemOf,
  placeSendsBackToTimes,
  placeTone,
  rosterActions,
  venueProblem,
} from "./places";
import { EMPTY_CLASS, EMPTY_GROUP_FILTERS, activeGroupFilters, classProblems, draftOfClass, toClassCreate, toClassUpdate, toGroupParams } from "./rules";
import type { ClassMine } from "./types";
import { shownForMs, toShownVenue, venueReadOptions, venueSaveOptions } from "./venue";

const A = "5a1f0c52-1111-4222-8333-444455556666";
const B = "6b2e1d63-2222-4333-8444-555566667777";

const problem = (status: number, code: string) => new ApiRequestError(status, { type: "about:blank", title: code, detail: code, status, code } as never);

describe("home group classes: how a refused request is read", () => {
  it("names every refusal the page tells apart", () => {
    expect(placeProblemOf(problem(409, "tutoring.section_full"))).toBe("sectionFull");
    expect(placeProblemOf(problem(409, "tutoring.enrolment_closed"))).toBe("closed");
    expect(placeProblemOf(problem(409, "tutoring.already_enrolled"))).toBe("alreadyRequested");
    expect(placeProblemOf(problem(409, "tutoring.learner_busy"))).toBe("learnerBusy");
    expect(placeProblemOf(problem(422, "tutoring.learner_not_eligible"))).toBe("notEligible");
    expect(placeProblemOf(problem(403, "tutoring.home_disabled"))).toBe("homeDisabled");
    expect(placeProblemOf(problem(409, "tutoring.group_place_expired"))).toBe("expired");
    expect(placeProblemOf(problem(404, "tutoring.group_section_not_found"))).toBe("gone");
    expect(placeProblemOf(problem(500, "internal_error"))).toBe("other");
    expect(placeProblemOf(new Error("network"))).toBe("other");
  });

  it("sends the family back to the times only when the time itself is the problem", () => {
    expect(["sectionFull", "closed", "gone"].every((p) => placeSendsBackToTimes(p as never))).toBe(true);
    expect(["alreadyRequested", "learnerBusy", "notEligible", "other"].some((p) => placeSendsBackToTimes(p as never))).toBe(false);
  });
});

describe("home group classes: what the screens may do follows the API", () => {
  it("lets the family cancel and read the venue only as the API says (a request has no venue)", () => {
    expect(placeActions({ status: "REQUESTED", capabilities: { canCancel: true, canReadVenue: false } })).toEqual({ cancel: true, venue: false });
    expect(placeActions({ status: "ACCEPTED", capabilities: { canCancel: true, canReadVenue: true } })).toEqual({ cancel: true, venue: true });
    expect(placeActions({ status: "REQUESTED", capabilities: { canReadVenue: true } })).toEqual({ cancel: false, venue: false });
    expect(placeActions({ status: "CANCELLED" })).toEqual({ cancel: false, venue: false });
  });

  it("gives the tutor accept and decline on a request and remove on a place, nothing on an ended one", () => {
    expect(rosterActions({ status: "REQUESTED" })).toEqual({ accept: true, decline: true, remove: false });
    expect(rosterActions({ status: "ACCEPTED" })).toEqual({ accept: false, decline: false, remove: true });
    expect(rosterActions({ status: "COMPLETED" })).toEqual({ accept: false, decline: false, remove: false });
  });

  it("counts waiting requests and accepted places", () => {
    expect(placeCounts([{ status: "REQUESTED" }, { status: "ACCEPTED" }, { status: "COMPLETED" }, { status: "REQUESTED" }])).toEqual({ waiting: 2, accepted: 2 });
    expect(placeCounts(undefined)).toEqual({ waiting: 0, accepted: 0 });
  });

  it("asks for the venue before a home time is published", () => {
    expect(canPublishHome({ venueGiven: true })).toBe(true);
    expect(canPublishHome({ venueGiven: false })).toBe(false);
    expect(canPublishHome({})).toBe(false);
  });

  it("knows its words and tones and falls back for a code it does not know", () => {
    expect(knownPlaceStatus("ACCEPTED")).toBe("ACCEPTED");
    expect(knownPlaceStatus("SOMETHING")).toBe("REQUESTED");
    expect(placeTone("ACCEPTED")).toBe("good");
    expect(placeTone("DECLINED")).toBe("bad");
    expect(placeTone("REQUESTED")).toBe("neutral");
    expect(knownPlaceReason("CLASS_FULL")).toBe("CLASS_FULL");
    expect(knownPlaceReason("EXPIRED")).toBe("EXPIRED");
    expect(knownPlaceReason("MIN_NOT_REACHED")).toBe("SYSTEM");
    expect(knownPlaceReason(undefined)).toBe("SYSTEM");
  });

  it("puts only an id in the address of a place", () => {
    expect(placeHref(A)).toBe(`/tutoring/group-places/${A}`);
  });

  it("says a price is arranged unless the tutor gave an informative one", () => {
    expect(homePriceLine(undefined)).toBe("arranged");
    expect(homePriceLine(15000)).toBe("informative");
    expect(isHomeClass("HOME")).toBe(true);
    expect(isHomeClass("ONLINE")).toBe(false);
    expect(isHomeClass(undefined)).toBe(false);
    expect(deliveryOf({ deliveryMode: "HOME" })).toBe("HOME");
    expect(deliveryOf({})).toBe("ONLINE");
  });
});

describe("the venue the tutor types", () => {
  it("needs 5 to 300 characters", () => {
    expect(venueProblem("1 a")).toBe("short");
    expect(venueProblem("   ")).toBe("short");
    expect(venueProblem("x".repeat(301))).toBe("long");
    expect(venueProblem("Bole, house 12, blue gate")).toBeNull();
  });

  it("is read through a one-shot mutation that is dropped at once, and only a venue that exists is shown", () => {
    expect(venueReadOptions(async () => ({}))).toMatchObject({ gcTime: 0, retry: false });
    expect(venueSaveOptions(async () => undefined)).toMatchObject({ gcTime: 0, retry: false });
    expect(toShownVenue({ venue: "Bole", readableUntil: "2026-12-20T10:00:00Z" })).toEqual({ venue: "Bole", readableUntil: "2026-12-20T10:00:00Z" });
    expect(toShownVenue({})).toBeNull();
    const now = Date.parse("2026-12-20T09:59:00Z");
    expect(shownForMs("2026-12-20T10:00:00Z", now)).toBe(60_000);
    expect(shownForMs(undefined, now)).toBe(120_000);
  });
});

describe("the areas a home class may be held in", () => {
  it("offers each area of the tutor's active home services once, by the person's language", () => {
    const options = homeAreaOptions(
      [
        { deliveryMode: "HOME", status: "ACTIVE", locations: [{ area: { id: A, name: { en: "Bole" } } }, { area: { id: B, name: { en: "Kirkos" } } }] },
        { deliveryMode: "HOME", status: "ACTIVE", locations: [{ area: { id: A, name: { en: "Bole" } } }] },
        { deliveryMode: "HOME", status: "PAUSED", locations: [{ area: { id: "paused", name: { en: "Paused" } } }] },
        { deliveryMode: "ONLINE", status: "ACTIVE", locations: [{ area: { id: "online", name: { en: "Online" } } }] },
      ],
      (names) => names?.en ?? "",
    );
    expect(options).toEqual([
      { value: A, label: "Bole" },
      { value: B, label: "Kirkos" },
    ]);
    expect(homeAreaOptions(undefined, () => "")).toEqual([]);
  });
});

describe("the tutor's class form for a class at a place", () => {
  const home = { ...EMPTY_CLASS, delivery: "HOME" as const, title: "Maths club", description: "Together", subjectId: A, childGroups: ["PRIMARY" as const], minutes: "60", minLearners: "2", maxLearners: "6" };

  it("needs an area and no price, and checks a price only when one is typed", () => {
    expect(classProblems(home, "KES", [60])).toEqual(["areaRequired"]);
    expect(classProblems({ ...home, areaId: B }, "KES", [60])).toEqual([]);
    expect(classProblems({ ...home, areaId: B, price: "abc" }, "KES", [60])).toEqual(["priceInvalid"]);
    expect(classProblems({ ...home, areaId: B, price: "125" }, "KES", [60])).toEqual([]);
    // an online class still needs its price
    expect(classProblems({ ...home, delivery: "ONLINE", price: "" }, "KES", [60])).toContain("priceInvalid");
  });

  it("sends a delivery and an area and no media format, and the price only when typed", () => {
    expect(toClassCreate({ ...home, areaId: B }, "KES")).toEqual({ title: "Maths club", description: "Together", subjectId: A, deliveryMode: "HOME", areaId: B, ageGroups: ["PRIMARY"], sessionMinutes: 60, minLearners: 2, maxLearners: 6 });
    expect(toClassCreate({ ...home, areaId: B, price: "125" }, "KES")).toMatchObject({ deliveryMode: "HOME", pricePerSessionMinor: 12500 });
    const online = toClassCreate({ ...EMPTY_CLASS, title: "Maths", description: "d", subjectId: A, childGroups: ["PRIMARY"], price: "10", minutes: "30" }, "KES");
    expect(online).not.toHaveProperty("deliveryMode");
    expect(online).toMatchObject({ mediaFormat: "VIDEO", pricePerSessionMinor: 1000 });
  });

  it("reads an existing class at a place and changes only the area and the informative price", () => {
    const mine: ClassMine = { id: B, title: "Maths club", description: "Together", subjectId: A, deliveryMode: "HOME", area: { id: A, name: { en: "Bole" } }, ageGroups: ["PRIMARY"], pricePerSessionMinor: 12500, sessionMinutes: 60, minLearners: 2, maxLearners: 6, status: "PUBLISHED" };
    const draft = draftOfClass(mine, (minor) => (minor / 100).toFixed(2));
    expect(draft).toMatchObject({ delivery: "HOME", areaId: A, price: "125.00" });
    expect(toClassUpdate(draft, mine, "KES")).toBeNull();
    expect(toClassUpdate({ ...draft, areaId: B }, mine, "KES")).toEqual({ areaId: B });
    expect(toClassUpdate({ ...draft, price: "" }, mine, "KES")).toEqual({ removePrice: true });
    expect(toClassUpdate({ ...draft, mediaFormat: "AUDIO" }, mine, "KES")).toBeNull();
  });
});

describe("the search of classes at a place", () => {
  it("sends the delivery only when chosen and counts it as a filter", () => {
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, delivery: "HOME" }, "KES")).toEqual({ deliveryMode: "HOME" });
    expect(toGroupParams(EMPTY_GROUP_FILTERS, "KES")).toEqual({});
    expect(activeGroupFilters({ ...EMPTY_GROUP_FILTERS, delivery: "ONLINE" })).toBe(1);
  });
});
