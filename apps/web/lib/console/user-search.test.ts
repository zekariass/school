import { describe, expect, it } from "vitest";
import { criteriaCount, parseUserSearch } from "./user-search";

const ID = "3F2A9C1E-5B7D-4E8A-9A01-0C2D4E6F8A10";

describe("parseUserSearch", () => {
  it("builds exactly one criterion for each kind", () => {
    const phone = parseUserSearch("phone", "+49 30 901820", { country: "DE" });
    const email = parseUserSearch("email", "  Someone@Example.COM ");
    const id = parseUserSearch("id", ` ${ID} `);
    expect(phone).toEqual({ ok: true, query: { phone: "+4930901820", country: "DE" } });
    expect(email).toEqual({ ok: true, query: { email: "someone@example.com" } });
    expect(id).toEqual({ ok: true, query: { id: ID.toLowerCase() } });
    for (const result of [phone, email, id]) {
      if (result.ok) expect(criteriaCount(result.query)).toBe(1);
    }
  });

  it("reads a national number in the given region", () => {
    expect(parseUserSearch("phone", "030 901820", { region: "DE", country: "DE" })).toEqual({
      ok: true,
      query: { phone: "+4930901820", country: "DE" },
    });
    // Without a region only a number with a plus sign can be read (D42: no country is assumed).
    expect(parseUserSearch("phone", "030 901820")).toEqual({ ok: false, problem: "phone" });
  });

  it("sends no country with an e-mail address or an id", () => {
    expect(parseUserSearch("email", "a@b.co", { country: "DE" })).toEqual({ ok: true, query: { email: "a@b.co" } });
    expect(parseUserSearch("id", ID, { country: "DE" })).toEqual({ ok: true, query: { id: ID.toLowerCase() } });
  });

  it("refuses empty and malformed input before any request", () => {
    expect(parseUserSearch("phone", "   ")).toEqual({ ok: false, problem: "required" });
    expect(parseUserSearch("phone", "12", { region: "DE" })).toEqual({ ok: false, problem: "phone" });
    expect(parseUserSearch("email", "not-an-address")).toEqual({ ok: false, problem: "email" });
    expect(parseUserSearch("id", "12345")).toEqual({ ok: false, problem: "id" });
    // No partial match and no wildcard: only a whole id passes.
    expect(parseUserSearch("id", ID.slice(0, 20))).toEqual({ ok: false, problem: "id" });
    expect(parseUserSearch("id", "*")).toEqual({ ok: false, problem: "id" });
  });
});
