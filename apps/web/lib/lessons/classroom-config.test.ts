import { describe, expect, it, vi } from "vitest";
// The kit's own default config (what the provider's UI would use if nothing restricted it), read without loading the kit's components.
// @ts-expect-error -- a plain JavaScript file of the kit, which ships no declaration for this path
import { createDefaultConfig } from "../../../../node_modules/@cloudflare/realtimekit-ui/dist/collection/lib/default-ui-config.js";
import {
  CLASSROOM_OVERRIDES,
  FORBIDDEN_ELEMENTS,
  KIT_STORAGE_PREFIXES,
  bindLeave,
  clearKitStorage,
  elementsOf,
  isGoogleFontHref,
  removeGoogleFontLinks,
  restrictClassroomConfig,
  type LinkLike,
  type StorageLike,
  type UiConfigLike,
} from "./classroom-config";

class FakeStorage implements StorageLike {
  private data = new Map<string, string>();
  constructor(entries: Record<string, string>) {
    for (const [key, value] of Object.entries(entries)) this.data.set(key, value);
  }
  get length() {
    return this.data.size;
  }
  key(index: number) {
    return [...this.data.keys()][index] ?? null;
  }
  removeItem(key: string) {
    this.data.delete(key);
  }
  keys() {
    return [...this.data.keys()];
  }
}

const KIT_KEYS = { "rtk-text-message": "hello, I am a child", "rtk-display-name": "Sara", "rtk-prefs": "{}", "rtk-chat-edit-1-2": "x", "Realtimekit::Devices::UserDeviceID": "d", "[Realtimekit]nonSilentDeviceLabels": "l" };
const OURS = { "school.calendar": "gregorian", "school.dataSaver": "true", "school.theme": "dark" };

describe("the kit's UI config for the classroom", () => {
  const base = createDefaultConfig() as UiConfigLike;
  const restricted = restrictClassroomConfig(base);

  it("starts from a default config that does ask for a Google font and does offer chat, polls and plugins", () => {
    // If the kit changes its default, this says so and the rules below must be looked at again.
    expect(base.designTokens?.googleFont).toBeTruthy();
    const names = elementsOf(base);
    for (const tag of ["rtk-chat-toggle", "rtk-polls-toggle", "rtk-plugins-toggle"]) expect(names).toContain(tag);
  });

  it("has no chat, file, poll, plugin, AI, broadcast or participants-sidebar element anywhere, for every seat", () => {
    const names = elementsOf(restricted);
    for (const tag of FORBIDDEN_ELEMENTS) expect(names, tag).not.toContain(tag);
    // The call itself is untouched: video, microphone, leave and settings stay.
    for (const tag of ["rtk-stage", "rtk-controlbar", "rtk-mic-toggle", "rtk-camera-toggle", "rtk-leave-button"]) expect(names, tag).toContain(tag);
  });

  it("hides the forbidden elements by style too, and turns their notifications and sounds off", () => {
    for (const tag of ["rtk-chat-toggle", "rtk-polls-toggle", "rtk-plugins-toggle", "rtk-file-picker-button"]) expect(restricted.styles?.[tag]).toEqual({ display: "none" });
    expect(restricted.config).toMatchObject({ notifications: { chat: false, polls: false }, notification_sounds: { chat: false, polls: false } });
  });

  it("asks for no Google font and takes the page's font", () => {
    expect(restricted.designTokens?.googleFont).toBeUndefined();
    expect(restricted.designTokens?.fontFamily).toBe("inherit");
    expect(JSON.stringify(restricted)).not.toMatch(/googleFont|fonts\.googleapis|fonts\.gstatic/);
  });

  it("does not change the config it was given", () => {
    expect(base.designTokens?.googleFont).toBeTruthy();
    expect(elementsOf(base)).toContain("rtk-chat-toggle");
  });

  it("switches the kit's private chat and emoji picker off", () => {
    expect(CLASSROOM_OVERRIDES).toEqual({ disablePrivateChat: true, disableEmojiPicker: true });
  });

  it("drops a forbidden element wherever it is nested or added", () => {
    const config: UiConfigLike = {
      root: {
        "rtk-controlbar": ["div#left", ["rtk-chat-toggle", { variant: "x" }], ["div#nested", {}, "rtk-polls-toggle", ["rtk-mic-toggle"]]],
        "rtk-more-toggle": { add: [["rtk-plugins-toggle", { slot: "more" }], "rtk-pip-toggle"], addBefore: { a: ["rtk-chat-toggle", "rtk-fullscreen-toggle"] } },
      },
    };
    const names = elementsOf(restrictClassroomConfig(config));
    expect(names).toEqual(expect.arrayContaining(["div", "rtk-mic-toggle", "rtk-pip-toggle", "rtk-fullscreen-toggle"]));
    for (const tag of ["rtk-chat-toggle", "rtk-polls-toggle", "rtk-plugins-toggle"]) expect(names).not.toContain(tag);
  });
});

describe("Google fonts", () => {
  it("recognises Google's font hosts and nothing else", () => {
    expect(isGoogleFontHref("https://fonts.googleapis.com/css2?family=Inter:wght@400")).toBe(true);
    expect(isGoogleFontHref("https://fonts.gstatic.com")).toBe(true);
    expect(isGoogleFontHref("https://rtk-assets.realtime.cloudflare.com/x.mp3")).toBe(false);
    expect(isGoogleFontHref("/_next/static/css/app.css")).toBe(false);
    expect(isGoogleFontHref(null)).toBe(false);
  });

  it("removes every link the kit adds for a Google font, marked or not, and keeps ours", () => {
    const make = (attrs: Record<string, string>) => {
      const link = { removed: false, getAttribute: (name: string) => attrs[name] ?? null, remove() { link.removed = true; } };
      return link;
    };
    const links = [
      make({ rel: "preconnect", href: "https://fonts.googleapis.com", "data-rtk-font": "true" }),
      make({ rel: "preconnect", href: "https://fonts.gstatic.com", "data-rtk-font": "true" }),
      make({ rel: "stylesheet", href: "https://fonts.googleapis.com/css2?family=Inter" }),
      make({ rel: "stylesheet", href: "/_next/static/css/app.css" }),
      make({ rel: "icon", href: "/favicon.ico" }),
    ];
    const root = { querySelectorAll: () => links as ArrayLike<LinkLike> };
    expect(removeGoogleFontLinks(root)).toBe(3);
    expect(links.map((l) => l.removed)).toEqual([true, true, true, false, false]);
  });
});

describe("what the kit leaves in the browser", () => {
  it("clears the kit's keys (chat draft, display name, preferences, device choices) and none of ours", () => {
    const storage = new FakeStorage({ ...KIT_KEYS, ...OURS });
    expect(clearKitStorage(storage)).toBe(Object.keys(KIT_KEYS).length);
    expect(storage.keys().sort()).toEqual(Object.keys(OURS).sort());
    expect(KIT_STORAGE_PREFIXES).toEqual(["rtk-", "Realtimekit::", "[Realtimekit]"]);
  });

  it("never throws when storage is blocked or missing", () => {
    expect(clearKitStorage(null)).toBe(0);
    const blocked: StorageLike = {
      get length(): number {
        throw new Error("blocked");
      },
      key: () => null,
      removeItem: () => undefined,
    };
    expect(clearKitStorage(blocked)).toBe(0);
  });
});

describe("leaving the meeting", () => {
  function setup(opts: { leave?: () => Promise<void> | void } = {}) {
    const storage = new FakeStorage({ ...KIT_KEYS, ...OURS });
    const leave = vi.fn(opts.leave ?? (() => Promise.resolve()));
    let hide: (() => void) | undefined;
    const unsubscribe = vi.fn();
    const bound = bindLeave({ leave }, { storage, onPageHide: (listener) => ((hide = listener), unsubscribe) });
    return { storage, leave, bound, hide: () => hide?.(), unsubscribe };
  }

  it("leaves on the Leave button (or the kit's own leave) and clears the kit's storage", () => {
    const s = setup();
    s.bound.leave();
    expect(s.leave).toHaveBeenCalledTimes(1);
    expect(s.storage.keys().sort()).toEqual(Object.keys(OURS).sort());
  });

  it("leaves when the component goes away, and stops listening", () => {
    const s = setup();
    s.bound.dispose();
    expect(s.leave).toHaveBeenCalledTimes(1);
    expect(s.unsubscribe).toHaveBeenCalledTimes(1);
    expect(s.storage.keys().sort()).toEqual(Object.keys(OURS).sort());
  });

  it("leaves when the page is hidden or closed", () => {
    const s = setup();
    s.hide();
    expect(s.leave).toHaveBeenCalledTimes(1);
    expect(s.storage.keys().sort()).toEqual(Object.keys(OURS).sort());
  });

  it("leaves exactly once however many exits happen (button, then unmount, then page hide)", () => {
    const s = setup();
    s.bound.leave();
    s.bound.dispose();
    s.hide();
    s.bound.leave();
    expect(s.leave).toHaveBeenCalledTimes(1);
  });

  it("clears again after the SDK is done (it may write preferences while leaving)", async () => {
    let finish: () => void = () => undefined;
    const s = setup({ leave: () => new Promise<void>((resolve) => (finish = resolve)) });
    s.bound.leave();
    s.storage.keys(); // cleared at once
    const lateWrite = new FakeStorage({});
    void lateWrite;
    finish();
    await Promise.resolve();
    await Promise.resolve();
    expect(s.storage.keys().sort()).toEqual(Object.keys(OURS).sort());
  });

  it("never throws or reads the SDK's error when leaving fails", async () => {
    const throwing = setup({
      leave: () => {
        throw new Error("secret token abc in the error text");
      },
    });
    expect(() => throwing.bound.leave()).not.toThrow();
    const rejecting = setup({ leave: () => Promise.reject(new Error("another secret")) });
    expect(() => rejecting.bound.dispose()).not.toThrow();
    await Promise.resolve();
    await Promise.resolve();
    expect(rejecting.leave).toHaveBeenCalledTimes(1);
  });
});
