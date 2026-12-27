import { readFileSync } from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { describe, expect, it } from "vitest";

/** Runs public/sw.js against a stand-in for the service worker scope and returns what it did. */
function load(windows: { url: string }[] = []) {
  const listeners = new Map<string, (event: unknown) => void>();
  const shown: { title: string; options: Record<string, unknown> }[] = [];
  const opened: string[] = [];
  const focused: string[] = [];
  const navigated: string[] = [];
  const clients = windows.map((w) => ({
    url: w.url,
    focus: () => {
      focused.push(w.url);
      return Promise.resolve({
        navigate: (href: string) => {
          navigated.push(href);
          return Promise.resolve();
        },
      });
    },
  }));
  const self = {
    location: new URL("https://school.example/sw.js"),
    registration: {
      showNotification: (title: string, options: Record<string, unknown>) => {
        shown.push({ title, options });
        return Promise.resolve();
      },
    },
    clients: {
      matchAll: () => Promise.resolve(clients),
      openWindow: (href: string) => {
        opened.push(href);
        return Promise.resolve(null);
      },
    },
    addEventListener: (type: string, listener: (event: unknown) => void) => listeners.set(type, listener),
  };
  const source = readFileSync(path.join(import.meta.dirname, "../../public/sw.js"), "utf8");
  vm.runInNewContext(source, { self, URL, console });

  async function push(payload: unknown, raw?: string) {
    const waits: Promise<unknown>[] = [];
    listeners.get("push")?.({
      data: { json: () => (raw !== undefined ? JSON.parse(raw) : payload) },
      waitUntil: (p: Promise<unknown>) => waits.push(p),
    });
    await Promise.all(waits);
  }
  async function click(data: unknown) {
    const waits: Promise<unknown>[] = [];
    let closed = false;
    listeners.get("notificationclick")?.({
      notification: { data, close: () => (closed = true) },
      waitUntil: (p: Promise<unknown>) => waits.push(p),
    });
    await Promise.all(waits);
    return closed;
  }
  return { push, click, shown, opened, focused, navigated };
}

const ID = "3f2b8c1e-5d4a-4e0b-9a7c-1b2d3e4f5a6b";

describe("public/sw.js", () => {
  it("shows the generic notification it was sent", async () => {
    const sw = load();
    await sw.push({ title: "New message", body: "Open the app", notificationId: ID, path: "/messages", urgent: false });
    expect(sw.shown).toEqual([
      { title: "New message", options: { body: "Open the app", data: { notificationId: ID, path: "/messages" }, requireInteraction: false, tag: ID } },
    ]);
  });

  it("keeps an urgent notification on screen until it is dealt with", async () => {
    const sw = load();
    await sw.push({ title: "Urgent", notificationId: ID, urgent: true });
    expect(sw.shown[0]?.options.requireInteraction).toBe(true);
  });

  it("shows nothing for a payload that is not what the server sends", async () => {
    const sw = load();
    await sw.push(null, "not json");
    await sw.push({ body: "no title" });
    await sw.push({ title: 42 });
    await sw.push("a string");
    expect(sw.shown).toEqual([]);
  });

  it("drops an unsafe path and an id that is not a UUID from the stored data", async () => {
    const sw = load();
    await sw.push({ title: "T", notificationId: "../x", path: "https://evil.example/" });
    expect(sw.shown[0]?.options.data).toEqual({ notificationId: null, path: null });
    expect(sw.shown[0]?.options).not.toHaveProperty("tag");
  });

  it("opens the inbox item by id, in a new window when the site is not open", async () => {
    const sw = load();
    expect(await sw.click({ notificationId: ID, path: "/messages" })).toBe(true);
    expect(sw.opened).toEqual([`https://school.example/notifications?open=${ID}`]);
  });

  it("focuses and navigates a window of the site that is already open", async () => {
    const sw = load([{ url: "https://school.example/en/feed" }]);
    await sw.click({ notificationId: ID, path: null });
    expect(sw.focused).toEqual(["https://school.example/en/feed"]);
    expect(sw.navigated).toEqual([`https://school.example/notifications?open=${ID}`]);
    expect(sw.opened).toEqual([]);
  });

  it("ignores a window of another origin", async () => {
    const sw = load([{ url: "https://other.example/" }]);
    await sw.click({ notificationId: ID });
    expect(sw.focused).toEqual([]);
    expect(sw.opened).toHaveLength(1);
  });

  it("never opens an address outside the site", async () => {
    for (const path of ["https://evil.example/x", "//evil.example/x", "/\\evil.example", "javascript:alert(1)", "/a\nb", "relative"]) {
      const sw = load();
      await sw.click({ notificationId: null, path });
      expect(sw.opened).toEqual(["https://school.example/notifications"]);
    }
  });

  it("opens a relative path when there is no id", async () => {
    const sw = load();
    await sw.click({ notificationId: null, path: "/announcements?x=1" });
    expect(sw.opened).toEqual(["https://school.example/announcements?x=1"]);
  });

  it("opens the inbox for a notification without data", async () => {
    const sw = load();
    await sw.click(undefined);
    expect(sw.opened).toEqual(["https://school.example/notifications"]);
  });

  it("makes no network request and imports nothing", () => {
    const source = readFileSync(path.join(import.meta.dirname, "../../public/sw.js"), "utf8");
    expect(source).not.toMatch(/\bfetch\s*\(|importScripts|\bimport\s|XMLHttpRequest|WebSocket/);
  });
});
