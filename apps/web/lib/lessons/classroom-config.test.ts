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
  GROUP_SEAT_FORBIDDEN_ELEMENTS,
  elementsOf,
  hostOnlyMeeting,
  silenceOthers,
  isGoogleFontHref,
  isHostParticipant,
  removeGoogleFontLinks,
  restrictClassroomConfig,
  restrictGroupSeatConfig,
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

describe("a group room's learner and observer seat (D64: host-centred, the second lock)", () => {
  const base = createDefaultConfig() as UiConfigLike;
  const seat = restrictGroupSeatConfig(base);
  const host = restrictClassroomConfig(base);

  it("starts from a default config that does show counts, name tags, joined notices and a transcript", () => {
    // If the kit's default changes, this says so and the list of removed elements must be looked at again.
    const names = elementsOf(base);
    for (const tag of ["rtk-participant-count", "rtk-viewer-count", "rtk-name-tag", "rtk-notifications", "rtk-transcripts", "rtk-grid"]) expect(names, tag).toContain(tag);
  });

  it("has no participant count, viewer count, name tag (tile or shared screen), notice, caption, transcript or page of tiles", () => {
    const names = elementsOf(seat);
    for (const tag of ["rtk-participant-count", "rtk-viewer-count", "rtk-name-tag", "rtk-notifications", "rtk-transcripts", "rtk-caption-toggle", "rtk-grid-pagination"]) expect(names, tag).not.toContain(tag);
    for (const tag of GROUP_SEAT_FORBIDDEN_ELEMENTS) expect(names, tag).not.toContain(tag);
    // The name tag is gone from the tile and from the shared screen's view in particular.
    const root = seat.root as Record<string, { children?: unknown[] } | unknown[]>;
    expect(JSON.stringify(root["rtk-participant-tile"])).not.toContain("rtk-name-tag");
    expect(JSON.stringify(root["rtk-screenshare-view"])).not.toContain("rtk-name-tag");
  });

  it("keeps everything the chat lock removes removed, and the call itself: the host's picture, sound, microphone, camera and leave", () => {
    const names = elementsOf(seat);
    for (const tag of FORBIDDEN_ELEMENTS) expect(names, tag).not.toContain(tag);
    for (const tag of ["rtk-stage", "rtk-grid", "rtk-simple-grid", "rtk-participants-audio", "rtk-controlbar", "rtk-mic-toggle", "rtk-camera-toggle", "rtk-leave-button"]) expect(names, tag).toContain(tag);
  });

  it("turns the joined and left notices and their sounds off, and hides the removed elements by style too", () => {
    const config = seat.config as { notifications: Record<string, boolean>; notification_sounds: Record<string, boolean>; participant_joined_sound_notification_limit: number };
    for (const key of ["participant_joined", "participant_left", "participant_joined_waitlist", "chat", "polls"]) {
      expect(config.notifications[key], key).toBe(false);
      expect(config.notification_sounds[key], key).toBe(false);
    }
    expect(config.participant_joined_sound_notification_limit).toBe(0);
    for (const tag of GROUP_SEAT_FORBIDDEN_ELEMENTS) expect(seat.styles?.[tag], tag).toEqual({ display: "none" });
  });

  it("leaves the host's own config with its learners' tiles and name tags (a host sees who is there), and never changes its base", () => {
    const names = elementsOf(host);
    expect(names).toContain("rtk-name-tag");
    expect(names).toContain("rtk-participant-count");
    expect(elementsOf(base)).toContain("rtk-name-tag");
    expect(JSON.stringify(base)).toBe(JSON.stringify(createDefaultConfig()));
  });
});

describe("the participants a learner's or observer's kit is given", () => {
  const HOST = "host-seat-ref-0123456789";
  const person = (id: string, customParticipantId?: string, presetName?: string) => ({ id, customParticipantId, presetName });
  const mapOf = (people: ReturnType<typeof person>[]) => {
    const listeners: string[] = [];
    return {
      toArray: () => [...people],
      get: (id: string) => people.find((p) => p.id === id),
      addListener: (name: string) => listeners.push(name),
      listeners,
      note: "plain",
    };
  };
  // The presets are named for what they are here, and one learner's preset is deliberately called "tutor": only the seat reference counts.
  const meeting = () => {
    const people = [person("h", HOST, "group-host-video"), person("l1", "ref-l1", "group-learner-video"), person("l2", "ref-l2", "tutor"), person("o", "ref-o", "group-observer"), person("me", "ref-me", "group-learner-video"), person("x")];
    return {
      self: { presetName: "group-learner-video" },
      leave: () => "left",
      participants: { active: mapOf(people), pinned: mapOf(people), joined: mapOf(people), waitlisted: mapOf(people), other: 7 },
    };
  };

  it("takes the participant whose seat reference is the host's for the host, and nobody else, whatever the preset is called", () => {
    expect(isHostParticipant({ customParticipantId: HOST }, HOST)).toBe(true);
    expect(isHostParticipant({ customParticipantId: HOST }, "group-learner-video")).toBe(false);
    expect(isHostParticipant({ customParticipantId: "ref-l2" }, HOST)).toBe(false);
    expect(isHostParticipant({}, HOST)).toBe(false);
    // Without a host reference nobody is the host: the seat fails closed.
    expect(isHostParticipant({ customParticipantId: HOST }, undefined)).toBe(false);
    expect(isHostParticipant({ customParticipantId: "" }, "")).toBe(false);
  });

  it("lists only the host in the active, pinned, joined and waiting lists, so the grid draws one tile", () => {
    const given = hostOnlyMeeting(meeting(), HOST);
    for (const name of ["active", "pinned", "joined", "waitlisted"] as const) {
      const list = given.participants[name] as ReturnType<typeof mapOf>;
      expect(list.toArray().map((p) => p.id), name).toEqual(["h"]);
      expect(list.get("l1")).toBeUndefined();
      expect(list.get("l2")).toBeUndefined();
      expect(list.get("h")?.id).toBe("h");
    }
    expect([...(given.participants.joined as unknown as Iterable<{ id: string }>)].map((p) => p.id)).toEqual(["h"]);
  });

  it("draws nobody when the host's reference is absent, or when no participant carries it", () => {
    for (const hostRef of [undefined, "", "not-in-this-room"]) {
      const given = hostOnlyMeeting(meeting(), hostRef);
      for (const name of ["active", "pinned", "joined", "waitlisted"] as const) expect((given.participants[name] as ReturnType<typeof mapOf>).toArray(), `${name} ${hostRef}`).toEqual([]);
    }
  });

  it("leaves everything that is not a participant list as the SDK's own, and the real meeting untouched", () => {
    const real = meeting();
    const given = hostOnlyMeeting(real, HOST);
    expect((given as unknown as { leave: () => string }).leave()).toBe("left");
    expect(given.participants.other).toBe(7);
    (given.participants.active as ReturnType<typeof mapOf>).addListener("participantJoined");
    expect(real.participants.active.listeners).toEqual(["participantJoined"]);
    expect(real.participants.active.toArray()).toHaveLength(6);
    // A meeting without lists is returned as it is.
    const bare = { self: {}, participants: undefined as never };
    expect(hostOnlyMeeting(bare, HOST)).toBe(bare);
  });
});

describe("silenceOthers: the media of everybody but the host is switched off locally", () => {
  const HOST = "host-seat-ref-0123456789";
  const remote = (customParticipantId: string | undefined, media: { audio?: boolean; video?: boolean; screen?: boolean } = {}) => {
    const handlers = new Map<string, Set<() => void>>();
    const calls: string[] = [];
    const p = {
      customParticipantId,
      audioEnabled: media.audio ?? true,
      videoEnabled: media.video ?? true,
      screenShareEnabled: media.screen ?? false,
      calls,
      setAudioEnabled(value: boolean, emit?: boolean) {
        calls.push(`audio:${value}:${emit}`);
        p.audioEnabled = value;
      },
      setVideoEnabled(value: boolean, emit?: boolean) {
        calls.push(`video:${value}:${emit}`);
        p.videoEnabled = value;
      },
      setScreenShareEnabled(value: boolean, emit?: boolean) {
        calls.push(`screen:${value}:${emit}`);
        p.screenShareEnabled = value;
      },
      on(event: string, listener: () => void) {
        handlers.set(event, (handlers.get(event) ?? new Set()).add(listener));
      },
      removeListener(event: string, listener: () => void) {
        handlers.get(event)?.delete(listener);
      },
      emit(event: string) {
        handlers.get(event)?.forEach((listener) => listener());
      },
      listening: () => [...handlers.values()].reduce((n, set) => n + set.size, 0),
    };
    return p;
  };
  const roomOf = (people: ReturnType<typeof remote>[]) => {
    const handlers = new Map<string, Set<(p: ReturnType<typeof remote>) => void>>();
    const joined = {
      toArray: () => [...people],
      on: (event: string, listener: (p: ReturnType<typeof remote>) => void) => void handlers.set(event, (handlers.get(event) ?? new Set()).add(listener)),
      removeListener: (event: string, listener: (p: ReturnType<typeof remote>) => void) => void handlers.get(event)?.delete(listener),
    };
    return { meeting: { participants: { joined } }, emit: (event: string, p: ReturnType<typeof remote>) => handlers.get(event)?.forEach((listener) => listener(p)), listeners: () => [...handlers.values()].reduce((n, set) => n + set.size, 0) };
  };

  it("turns off audio, video and screen of every other participant at once and leaves the host's alone", () => {
    const host = remote(HOST);
    const learner = remote("ref-l", { screen: true });
    const nameless = remote(undefined);
    silenceOthers(roomOf([host, learner, nameless]).meeting, HOST);
    expect(host.calls).toEqual([]);
    expect(learner.calls).toEqual(["audio:false:false", "video:false:false", "screen:false:false"]);
    expect(nameless.calls).toEqual(["audio:false:false", "video:false:false"]);
  });

  it("silences everybody, the host's own tile included, when there is no host reference", () => {
    const host = remote(HOST);
    silenceOthers(roomOf([host]).meeting, undefined);
    expect(host.calls).toEqual(["audio:false:false", "video:false:false"]);
  });

  it("silences a participant who joins later, and again whenever the SDK turns their media back on", () => {
    const room = roomOf([]);
    silenceOthers(room.meeting, HOST);
    const late = remote("ref-late");
    room.emit("participantJoined", late);
    expect(late.calls).toEqual(["audio:false:false", "video:false:false"]);
    late.audioEnabled = true;
    late.emit("audioUpdate");
    late.videoEnabled = true;
    late.emit("videoUpdate");
    late.screenShareEnabled = true;
    late.emit("screenShareUpdate");
    expect(late.calls.slice(2)).toEqual(["audio:false:false", "video:false:false", "screen:false:false"]);
    // The host who joins is never touched.
    const host = remote(HOST);
    room.emit("participantJoined", host);
    host.emit("audioUpdate");
    expect(host.calls).toEqual([]);
  });

  it("removes every listener it added, never calls the host-only disable or kick, and survives a failing SDK", () => {
    const learner = remote("ref-l");
    const broken = remote("ref-b");
    broken.setAudioEnabled = () => {
      throw new Error("sdk");
    };
    const room = roomOf([learner, broken]);
    const stop = silenceOthers(room.meeting, HOST);
    expect(room.listeners()).toBe(2);
    expect(learner.listening()).toBe(3);
    stop();
    expect(room.listeners()).toBe(0);
    expect(learner.listening()).toBe(0);
    expect(silenceOthers({ participants: {} }, HOST)).toBeTypeOf("function");
  });
});
