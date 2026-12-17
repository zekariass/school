import { QueryClient } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";
import { refreshAfterLessonChange, tk } from "./queries";

describe("refreshAfterLessonChange", () => {
  it("refreshes the timetable itself, whose lesson count decides whether it can be published", async () => {
    const client = new QueryClient();
    const stale = [tk.version("s", "v"), tk.entries("s", "v"), tk.coverage("s", "v"), tk.versions("s")];
    const kept = [tk.check("s", "v", {}), tk.version("s", "other")];
    for (const key of [...stale, ...kept]) client.setQueryData(key, {});

    await refreshAfterLessonChange(client, "s", "v");

    for (const key of stale) expect(client.getQueryState(key)?.isInvalidated).toBe(true);
    for (const key of kept) expect(client.getQueryState(key)?.isInvalidated).toBe(false);
  });

  it("names every opened timetable for a changed requirement", async () => {
    const client = new QueryClient();
    client.setQueryData(tk.coverage("s", "v"), {});
    await client.invalidateQueries({ queryKey: tk.allVersionDetails("s") });
    expect(client.getQueryState(tk.coverage("s", "v"))?.isInvalidated).toBe(true);
  });
});
