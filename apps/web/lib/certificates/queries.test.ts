import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
vi.mock("@/lib/api-client", () => ({ getBrowserApi: () => ({ GET: get }) }));

import { fetchLogoId } from "./queries";

const school = (body: object) => ({ data: body, response: new Response(null, { status: 200 }) });

describe("fetchLogoId", () => {
  beforeEach(() => get.mockReset());

  it("returns the logo's media id", async () => {
    get.mockResolvedValue(school({ logo: { id: "m-1" } }));
    expect(await fetchLogoId("sunrise")).toBe("m-1");
  });

  it("returns null, never undefined, for a school without a logo (TanStack Query refuses undefined data)", async () => {
    get.mockResolvedValue(school({}));
    expect(await fetchLogoId("sunrise")).toBeNull();
  });
});
