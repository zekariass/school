import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
vi.mock("@/lib/api-client", () => ({ getBrowserApi: () => ({ GET: get }) }));

import { openDocument } from "./queries";

const ok = (url: string) => ({ data: { url, variant: "MEDIUM", expiresAt: "2030-01-01T00:00:00Z" }, response: new Response(null, { status: 200 }) });

describe("openDocument", () => {
  const open = vi.fn();
  beforeEach(() => {
    get.mockReset();
    open.mockReset();
    vi.stubGlobal("window", { open });
  });
  afterEach(() => vi.unstubAllGlobals());

  it("opens an image through its MEDIUM rendition, never the original", async () => {
    get.mockResolvedValue(ok("https://files.example/medium"));
    await openDocument("m-1", "image");
    expect(get).toHaveBeenCalledWith("/api/v1/media/{id}/url", expect.objectContaining({ params: { path: { id: "m-1" }, query: { variant: "MEDIUM" } } }));
    expect(open).toHaveBeenCalledWith("https://files.example/medium", "_blank", "noopener,noreferrer");
  });

  it("opens a PDF through its original", async () => {
    get.mockResolvedValue(ok("https://files.example/original"));
    await openDocument("m-2", "pdf");
    expect(get).toHaveBeenCalledWith("/api/v1/media/{id}/url", expect.objectContaining({ params: { path: { id: "m-2" }, query: { variant: "ORIGINAL" } } }));
  });

  it("bypasses the HTTP cache so a signed link of an identity document is never reused", async () => {
    get.mockResolvedValue(ok("https://files.example/x"));
    await openDocument("m-3", "image");
    expect(get.mock.calls[0]?.[1]).toMatchObject({ cache: "no-store" });
  });

  it("opens nothing when the API refuses", async () => {
    get.mockResolvedValue({ error: { status: 404 }, response: new Response(null, { status: 404 }) });
    await expect(openDocument("m-4", "image")).rejects.toBeTruthy();
    expect(open).not.toHaveBeenCalled();
  });
});
