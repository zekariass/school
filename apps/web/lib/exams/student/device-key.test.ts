import { describe, expect, it } from "vitest";
import { createDeviceKeys, DEVICE_KEY_PATTERN, type TabStore } from "./device-key";
import { endAfterRefusal, examActions, requestTimeoutMs } from "./model";

const USER = "018f0000-0000-7000-8000-000000000001";
const SITTING = "018f0000-0000-7000-8000-000000000002";

function tab(values = new Map<string, string>()) {
  const store: TabStore = {
    getItem: (name) => values.get(name) ?? null,
    setItem: (name, value) => void values.set(name, value),
    removeItem: (name) => void values.delete(name),
    key: (index) => [...values.keys()][index] ?? null,
    get length() {
      return values.size;
    },
  };
  let made = 0;
  const keys = createDeviceKeys(
    () => store,
    (count) => new Uint8Array(count).fill(++made),
  );
  return { keys, values };
}

describe("the device key of a tab", () => {
  it("is random, of the API's shape, and the same for the sitting while the page lives", () => {
    const { keys, values } = tab();
    const key = keys.forSitting(USER, SITTING);
    expect(key).toMatch(DEVICE_KEY_PATTERN);
    expect(keys.forSitting(USER, SITTING)).toBe(key);
    expect(values.size).toBe(0);
  });

  const running = [{ userId: USER, sittingId: SITTING }];

  it("survives a reload during an exam, and leaves the storage as soon as the exam page opens", () => {
    const first = tab();
    const key = first.keys.forSitting(USER, SITTING);
    // A duplicated tab copies the storage of a running page: the key is not in it.
    expect(first.values.size).toBe(0);
    first.keys.leave(running);
    const reloaded = tab(first.values);
    reloaded.keys.claim(USER, SITTING);
    expect(reloaded.values.size).toBe(0);
    expect(reloaded.keys.forSitting(USER, SITTING)).toBe(key);
  });

  it("is written on the way out only for an exam that is running", () => {
    const { keys, values } = tab();
    keys.forSitting(USER, SITTING);
    keys.leave([]);
    expect(values.size).toBe(0);
  });

  it("stays with the tab after the student left an attempt that goes on, over several reloads", () => {
    const first = tab();
    const key = first.keys.forSitting(USER, SITTING);
    first.keys.keep(USER, SITTING);
    first.keys.leave([]);
    const second = tab(first.values);
    second.keys.claim(USER, SITTING);
    expect(second.values.size).toBe(0);
    second.keys.leave([]);
    const third = tab(second.values);
    expect(third.keys.forSitting(USER, SITTING)).toBe(key);
    third.keys.discard(USER, SITTING);
    third.keys.leave([]);
    expect(third.values.size).toBe(0);
  });

  it("is gone after sign-out, from memory and from the tab", () => {
    const { keys, values } = tab(new Map([["school.exam.left.over", "x"], ["school.calendar", "kept"]]));
    const key = keys.forSitting(USER, SITTING);
    keys.leave(running);
    keys.forgetAll();
    expect([...values.keys()]).toEqual(["school.calendar"]);
    keys.leave(running);
    expect(values.size).toBe(1);
    expect(keys.forSitting(USER, SITTING)).not.toBe(key);
  });

  it("is deleted when the attempt ends and works without storage", () => {
    const { keys, values } = tab();
    keys.forSitting(USER, SITTING);
    keys.leave(running);
    keys.discard(USER, SITTING);
    keys.leave(running);
    expect(values.size).toBe(0);
    const blocked = createDeviceKeys(
      () => {
        throw new Error("blocked");
      },
      (count) => new Uint8Array(count),
    );
    expect(blocked.forSitting(USER, SITTING)).toMatch(DEVICE_KEY_PATTERN);
    expect(() => blocked.forSitting("../x", SITTING)).toThrow();
  });
});

describe("what the screens decide", () => {
  it("offers a start from the card's own flags", () => {
    expect(examActions({ canStart: true, attempt: "IN_PROGRESS", state: "OPEN" })).toEqual({ open: true, resume: true, over: false });
    expect(examActions({ canStart: false, attempt: "NOT_STARTED", state: "SCHEDULED" }).open).toBe(false);
  });

  it("says the time ran out only when the server's clock does", () => {
    expect(endAfterRefusal(false, true)).toBe("timeUp");
    expect(endAfterRefusal(false, false)).toBe("closed");
    expect(endAfterRefusal(true, true)).toBe("unavailable");
  });

  it("never lets a save hang long past the time left", () => {
    expect(requestTimeoutMs(null)).toBe(20_000);
    expect(requestTimeoutMs(600_000)).toBe(20_000);
    expect(requestTimeoutMs(7000)).toBe(5000);
    expect(requestTimeoutMs(0)).toBe(2000);
  });
});
