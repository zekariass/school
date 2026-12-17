import { afterEach, describe, expect, it, vi } from "vitest";
import { signOut } from "@/lib/sign-out";
import { examDeviceKeys } from "./device-keys";
import { liveExams } from "./live";
import type { ExamRun } from "./run";

afterEach(() => vi.unstubAllGlobals());

/** The browser parts sign-out touches, and a live run whose answers can (or cannot) be sent. */
function tab(sendable: boolean) {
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
      expired: () => false,
      abandon: () => {
        waiting = false;
        steps.push("give up the run");
      },
      saveNow: async () => {
        steps.push("send answers");
        waiting = !sendable;
        return sendable;
      },
    } as unknown as ExamRun;
    liveExams.open("u", "s", () => ({ userId: "u", sittingId: "s", accessCodeRequired: false, run }));
    examDeviceKeys();
    const confirm = (go: boolean) => async () => {
      steps.push("ask");
      return go;
    };
    return { steps, confirm };
}

describe("signing out with an exam in the tab", () => {
  it("sends what waits while the session lasts, then leaves no device key behind", async () => {
    const { steps, confirm } = tab(true);
    await expect(signOut("en", confirm(false))).resolves.toBe(true);
    expect(steps).toEqual(["send answers", "give up the run", "logout", "go /en/sign-in with 0 keys stored"]);
  });

  it("asks before the session ends when answers cannot be sent, and stays if told to", async () => {
    const { steps, confirm } = tab(false);
    await expect(signOut("en", confirm(false))).resolves.toBe(false);
    expect(steps).toEqual(["send answers", "ask"]);
    steps.length = 0;
    await expect(signOut("en", confirm(true))).resolves.toBe(true);
    expect(steps).toEqual(["send answers", "ask", "give up the run", "logout", "go /en/sign-in with 0 keys stored"]);
  });
});
