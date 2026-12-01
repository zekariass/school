import { describe, expect, it } from "vitest";
import {
  ACTION_CHIPS,
  EMPTY_DRAFT,
  auditApiQuery,
  auditFiltersToQuery,
  draftFromFilters,
  filtersFromDraft,
  hasAuditFilters,
  parseAuditFilters,
  toggleActionPrefix,
} from "./audit-filters";

const ID_A = "3f2a9c1e-5b7d-4e8a-9a01-0c2d4e6f8a10";
const ID_B = "a1b2c3d4-e5f6-4789-8abc-def012345678";
const search = (query: string) => new URLSearchParams(query);

describe("parseAuditFilters", () => {
  it("reads every filter", () => {
    const filters = parseAuditFilters(
      search(`actor=${ID_A}&action=user.&targetType=USER&target=${ID_B}&school=${ID_A}&from=2026-12-01T05:00:00Z&to=2026-12-02T05:00:00.000Z`),
    );
    expect(filters).toEqual({
      actorUserId: ID_A,
      actionPrefix: "user.",
      targetType: "USER",
      targetId: ID_B,
      schoolId: ID_A,
      from: "2026-12-01T05:00:00.000Z",
      to: "2026-12-02T05:00:00.000Z",
    });
  });

  it("drops anything that is not an id, a code or an instant", () => {
    const filters = parseAuditFilters(
      search("actor=alice&action=has space&targetType=a/b&target=12&school=%3Cscript%3E&from=yesterday&to=2026-13-45T00:00:00Z"),
    );
    expect(filters).toEqual({});
  });

  it("lower-cases ids and ignores empty values", () => {
    expect(parseAuditFilters(search(`actor=${ID_A.toUpperCase()}&action=`))).toEqual({ actorUserId: ID_A });
  });
});

describe("auditFiltersToQuery", () => {
  it("writes a stable query with only the filters that are set", () => {
    expect(auditFiltersToQuery({})).toBe("");
    expect(auditFiltersToQuery({ to: "2026-12-02T05:00:00.000Z", actionPrefix: "safeguarding.", actorUserId: ID_A })).toBe(
      `actor=${ID_A}&action=safeguarding.&to=2026-12-02T05%3A00%3A00.000Z`,
    );
  });

  it("round-trips through parse", () => {
    const filters = {
      actorUserId: ID_A,
      actionPrefix: "moderation.",
      targetType: "CASE",
      targetId: ID_B,
      schoolId: ID_B,
      from: "2026-12-01T05:00:00.000Z",
      to: "2026-12-02T05:00:00.000Z",
    };
    expect(parseAuditFilters(search(auditFiltersToQuery(filters)))).toEqual(filters);
  });
});

describe("helpers", () => {
  it("knows when a filter is set", () => {
    expect(hasAuditFilters({})).toBe(false);
    expect(hasAuditFilters({ schoolId: ID_A })).toBe(true);
  });

  it("sends only set filters to the API", () => {
    expect(auditApiQuery({ actionPrefix: "user.", targetType: undefined, schoolId: "" })).toEqual({ actionPrefix: "user." });
  });

  it("toggles the quick action chips", () => {
    expect(ACTION_CHIPS).toEqual(["safeguarding.", "moderation.", "user.", "support."]);
    expect(toggleActionPrefix({ schoolId: ID_A }, "user.")).toEqual({ schoolId: ID_A, actionPrefix: "user." });
    expect(toggleActionPrefix({ actionPrefix: "user.", schoolId: ID_A }, "support.")).toEqual({ schoolId: ID_A, actionPrefix: "support." });
    expect(toggleActionPrefix({ actionPrefix: "user.", schoolId: ID_A }, "user.")).toEqual({ schoolId: ID_A });
  });
});

describe("filtersFromDraft", () => {
  it("reads picked times on the clock of the given zone", () => {
    const berlin = filtersFromDraft({ ...EMPTY_DRAFT, fromLocal: "2026-12-01T09:30", toLocal: "2026-12-01T18:00" }, "Europe/Berlin");
    expect(berlin).toEqual({ ok: true, filters: { from: "2026-12-01T08:30:00.000Z", to: "2026-12-01T17:00:00.000Z" } });
    const newYork = filtersFromDraft({ ...EMPTY_DRAFT, fromLocal: "2026-12-01T09:30" }, "America/New_York");
    expect(newYork).toEqual({ ok: true, filters: { from: "2026-12-01T14:30:00.000Z" } });
  });

  it("trims ids and codes", () => {
    const result = filtersFromDraft({ ...EMPTY_DRAFT, actorUserId: ` ${ID_A.toUpperCase()} `, actionPrefix: " user. " }, "UTC");
    expect(result).toEqual({ ok: true, filters: { actorUserId: ID_A, actionPrefix: "user." } });
  });

  it("reports each problem against its field", () => {
    const result = filtersFromDraft(
      { ...EMPTY_DRAFT, actorUserId: "nope", targetId: "1234", actionPrefix: "a b", targetType: "x/y", schoolId: "z", fromLocal: "2026-12-01" },
      "UTC",
    );
    expect(result).toEqual({
      ok: false,
      problems: { actorUserId: "uuid", targetId: "uuid", schoolId: "uuid", actionPrefix: "code", targetType: "code", fromLocal: "time" },
    });
  });

  it("refuses a time that does not exist in the zone and a range that ends before it starts", () => {
    // 02:30 on the spring-forward day does not exist in Berlin.
    expect(filtersFromDraft({ ...EMPTY_DRAFT, fromLocal: "2027-03-28T02:30" }, "Europe/Berlin")).toEqual({
      ok: false,
      problems: { fromLocal: "time" },
    });
    expect(filtersFromDraft({ ...EMPTY_DRAFT, fromLocal: "2026-12-02T10:00", toLocal: "2026-12-02T09:00" }, "UTC")).toEqual({
      ok: false,
      problems: { toLocal: "range" },
    });
  });
});

describe("draftFromFilters", () => {
  it("shows instants on the wall clock of the zone and survives a round trip", () => {
    const filters = { actionPrefix: "user.", from: "2026-12-01T08:30:00.000Z", to: "2026-12-01T17:00:00.000Z" };
    const draft = draftFromFilters(filters, "Europe/Berlin");
    expect(draft).toMatchObject({ actionPrefix: "user.", fromLocal: "2026-12-01T09:30", toLocal: "2026-12-01T18:00" });
    expect(filtersFromDraft(draft, "Europe/Berlin")).toEqual({ ok: true, filters });
  });

  it("is empty without filters", () => {
    expect(draftFromFilters({}, "UTC")).toEqual(EMPTY_DRAFT);
  });
});
