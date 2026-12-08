import { describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { startForPageUser } from "./start";

describe("starting from the introduction", () => {
  it("starts only while the page's own user is signed in", async () => {
    const start = vi.fn(async () => "session");
    await expect(startForPageUser("a", async () => "a", start)).resolves.toEqual({ kind: "started", value: "session" });
    expect(start).toHaveBeenCalledTimes(1);
  });

  it("starts nothing for somebody else or when signed out", async () => {
    const start = vi.fn(async () => "session");
    await expect(startForPageUser("a", async () => "b", start)).resolves.toEqual({ kind: "otherUser" });
    const signedOut = async (): Promise<string> => Promise.reject(new ApiRequestError(401));
    await expect(startForPageUser("a", signedOut, start)).resolves.toEqual({ kind: "otherUser" });
    expect(start).not.toHaveBeenCalled();
  });

  it("starts nothing when it cannot ask who is signed in", async () => {
    const start = vi.fn(async () => "session");
    const error = new TypeError("offline");
    await expect(startForPageUser("a", async () => Promise.reject(error), start)).resolves.toEqual({ kind: "unchecked", error });
    expect(start).not.toHaveBeenCalled();
  });
});
