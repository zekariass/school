import { afterEach, describe, expect, it, vi } from "vitest";
import { signOut } from "@/lib/sign-out";
import { examDeviceKeys } from "./device-keys";
import { liveExams } from "./live";
import type { ExamRun } from "./run";

afterEach(() => vi.unstubAllGlobals());

describe("signing out with an exam in the tab", () => {
  it("sends what waits while the session lasts, then leaves no device key behind", async () => {
    const steps: string[] = [];
    const stored = new Map([["school.exam.left.over", "x"]]);
    vi.stubGlobal("window", {
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      crypto: globalThis.crypto,
      sessionStorage: {
        getItem: (name: string) => stored.get(name) ?? null,
        setItem: (name: string, value: string) => void stored.set(name, value),
        removeItem: (name: string) => void stored.delete(name),
        key: (index: number) => [...stored.keys()][index] ?? null,
        get length() {
          return stored.size;
        },
      },
      location: { assign: (to: string) => steps.push(`go ${to} with ${stored.size} keys stored`) },
    });
    vi.stubGlobal("sessionStorage", { removeItem: () => undefined });
    vi.stubGlobal("fetch", async () => void steps.push("logout"));
    let waiting = true;
    const run = {
      unsaved: () => waiting,
      saveNow: async () => {
        steps.push("send answers");
        waiting = false;
        return true;
      },
    } as unknown as ExamRun;
    liveExams.open("u", "s", () => ({ userId: "u", sittingId: "s", accessCodeRequired: false, run }));
    examDeviceKeys();

    await signOut("en");
    expect(steps).toEqual(["send answers", "logout", "go /en/sign-in with 0 keys stored"]);
    liveExams.remove("u", "s");
  });
});
