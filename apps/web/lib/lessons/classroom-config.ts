/**
 * What the online classroom (the provider's UI kit, M46w) is allowed to show and to leave behind. Pure and framework-free, so
 * the rules are tested without the kit:
 *
 * - **No messaging between participants.** The kit's chat is an unmoderated side channel between an adult and a child, keeps
 *   drafts in `localStorage` and can send files; polls, plugins and broadcast messages are the same kind of channel. Every
 *   element that opens one is removed from the kit's UI config for every seat, and the emoji picker and private chat are
 *   switched off. (The presets at the provider have these off too: docs/ops/Runbook.md 19.1; this is the second lock.)
 * - **No Google font.** The kit's default config asks for the Inter font from Google, which adds `<link>` elements to
 *   `fonts.googleapis.com` and `fonts.gstatic.com` and so tells a third party who is in a lesson. The config has no `googleFont`,
 *   and any such link that still appears is removed at once.
 * - **Nothing left behind.** The kit keeps a chat draft, the person's display name (a child's first name), preferences and device
 *   choices in `localStorage` (`rtk-*`, `Realtimekit::*`, `[Realtimekit]*`); they are cleared when the person leaves.
 * - **Leave means leave.** The kit's `leaveOnUnmount` is off by default and nothing else ends the meeting, so a seat would stay
 *   in the room (and keep billing and showing as present) after the page is gone: `bindLeave` ends it exactly once, on the Leave
 *   button, when the component goes, and when the page is hidden or closed.
 */

/** Kit elements that open a participant-to-participant channel or carry files, polls, plugins or AI notes. */
export const FORBIDDEN_ELEMENTS: readonly string[] = [
  "rtk-chat",
  "rtk-chat-toggle",
  "rtk-chat-composer-ui",
  "rtk-chat-selector",
  "rtk-file-picker-button",
  "rtk-file-dropzone",
  "rtk-emoji-picker-button",
  "rtk-polls",
  "rtk-polls-toggle",
  "rtk-poll-form",
  "rtk-plugins",
  "rtk-plugins-toggle",
  "rtk-plugin-main",
  "rtk-ai",
  "rtk-ai-toggle",
  "rtk-broadcast-message-modal",
  // The sidebar is only reachable through these toggles; with them gone nobody can open a chat tab in it.
  "rtk-participants-toggle",
];

/** The kit's own switches (its `overrides` prop). */
export const CLASSROOM_OVERRIDES = { disablePrivateChat: true, disableEmojiPicker: true } as const;

type Element = string | [string, Record<string, unknown>?, ...unknown[]];
interface UiRootEntry {
  state?: string;
  states?: string[];
  props?: Record<string, unknown>;
  children?: Element[];
  add?: Element[];
  prepend?: Element[];
  remove?: string[];
  addBefore?: Record<string, Element[]>;
}
export interface UiConfigLike {
  designTokens?: { googleFont?: string; fontFamily?: string };
  styles?: Record<string, Record<string, string>>;
  root?: Record<string, Element[] | UiRootEntry>;
  config?: Record<string, unknown>;
}

const tagOf = (element: Element): string => (typeof element === "string" ? element : (element[0] ?? "")).split(/[#.[]/)[0] ?? "";

const isElementLike = (value: unknown): value is Element => typeof value === "string" || Array.isArray(value);

function cleanElements(elements: readonly unknown[], forbidden: readonly string[] = FORBIDDEN_ELEMENTS): Element[] {
  const kept: Element[] = [];
  for (const element of elements) {
    if (!isElementLike(element) || forbidden.includes(tagOf(element))) continue;
    if (typeof element === "string") {
      kept.push(element);
      continue;
    }
    const [tag, props, ...children] = element;
    const nested = cleanElements(children, forbidden);
    kept.push((props === undefined && nested.length === 0 ? [tag] : [tag, props ?? {}, ...nested]) as Element);
  }
  return kept;
}

/** The root of a config with every element of `forbidden` taken out (a copy). */
function withoutElements(root: UiConfigLike["root"], forbidden: readonly string[]): Record<string, Element[] | UiRootEntry> {
  const out: Record<string, Element[] | UiRootEntry> = {};
  for (const [selector, value] of Object.entries(root ?? {})) {
    if (Array.isArray(value)) {
      out[selector] = cleanElements(value, forbidden);
      continue;
    }
    const entry: UiRootEntry = { ...value };
    if (entry.children) entry.children = cleanElements(entry.children, forbidden);
    if (entry.add) entry.add = cleanElements(entry.add, forbidden);
    if (entry.prepend) entry.prepend = cleanElements(entry.prepend, forbidden);
    if (entry.addBefore) entry.addBefore = Object.fromEntries(Object.entries(entry.addBefore).map(([key, list]) => [key, cleanElements(list, forbidden)]));
    out[selector] = entry;
  }
  return out;
}

/**
 * The kit's default UI config without any messaging element, without the Google font and with the chat and polls
 * notifications off. The base is copied, never changed.
 */
export function restrictClassroomConfig<T extends UiConfigLike>(base: T): T {
  const copy = JSON.parse(JSON.stringify(base)) as UiConfigLike;
  copy.designTokens = { ...copy.designTokens, fontFamily: "inherit" };
  delete copy.designTokens.googleFont;
  copy.root = withoutElements(copy.root, FORBIDDEN_ELEMENTS);
  copy.styles = { ...copy.styles, ...Object.fromEntries(FORBIDDEN_ELEMENTS.map((tag) => [tag, { display: "none" }])) };
  copy.config = {
    ...copy.config,
    notifications: { ...(copy.config?.notifications as object | undefined), chat: false, polls: false },
    notification_sounds: { ...(copy.config?.notification_sounds as object | undefined), chat: false, polls: false },
  };
  return copy as T;
}

// --- a group room's learner and observer seats (D64: host-centred) -----------------------------------------------------------

/**
 * Elements that tell a learner or an observer **who else is in the room**: the counts of participants and viewers, the names on
 * tiles (and on a shared screen), the "X joined" and "X left" notices, the captions and transcript (they name the speaker), the
 * pages of the grid and the host's controls over other people. The provider's group presets already hide the other participants
 * (docs/ops/Runbook.md 19.1: the first lock); this is the second.
 */
export const GROUP_SEAT_FORBIDDEN_ELEMENTS: readonly string[] = [
  "rtk-participant-count",
  "rtk-viewer-count",
  "rtk-transcripts",
  "rtk-caption-toggle",
  "rtk-name-tag",
  "rtk-notifications",
  "rtk-grid-pagination",
  "rtk-mute-all-button",
  "rtk-breakout-rooms-toggle",
  "rtk-stage-toggle",
  "rtk-webinar-stage-toggle",
];

/** The kit's notices and sounds about other participants, all off. */
const PARTICIPANT_NOTICES = { participant_joined: false, participant_left: false, participant_joined_waitlist: false, chat: false, polls: false } as const;

/**
 * The config of a **group room's learner or observer seat**: everything `restrictClassroomConfig` removes, plus every element that
 * shows who else is in the room (`GROUP_SEAT_FORBIDDEN_ELEMENTS`), with the participant-joined and -left notices and their sounds
 * off. The host's own seat keeps the full kit (a host sees their learners' tiles). The base is copied, never changed.
 */
export function restrictGroupSeatConfig<T extends UiConfigLike>(base: T): T {
  const classroom = restrictClassroomConfig(base);
  const forbidden = [...FORBIDDEN_ELEMENTS, ...GROUP_SEAT_FORBIDDEN_ELEMENTS];
  const copy = JSON.parse(JSON.stringify(classroom)) as UiConfigLike;
  copy.root = withoutElements(copy.root, forbidden);
  copy.styles = { ...copy.styles, ...Object.fromEntries(GROUP_SEAT_FORBIDDEN_ELEMENTS.map((tag) => [tag, { display: "none" }])) };
  copy.config = {
    ...copy.config,
    notifications: { ...(copy.config?.notifications as object | undefined), ...PARTICIPANT_NOTICES },
    notification_sounds: { ...(copy.config?.notification_sounds as object | undefined), ...PARTICIPANT_NOTICES },
    participant_joined_sound_notification_limit: 0,
  };
  return copy as T;
}

/** Preset names that belong to a learner's or an observer's seat (the Runbook's names: "Group learner, video", "Group observer"). */
export const NON_HOST_PRESET = /learner|observer|viewer|student/i;

/**
 * Whether a participant is the room's host, as far as the client can tell: its preset is not the seat's own and does not read as a
 * learner's or an observer's. The provider's presets decide who is hidden (the first lock, verified at the staging gate, Runbook
 * 19.4); this keeps anything else out of the grid.
 */
export function isHostParticipant(participant: { presetName?: string | undefined }, selfPreset: string | undefined): boolean {
  const name = participant.presetName;
  if (!name) return false;
  if (selfPreset !== undefined && name === selfPreset) return false;
  return !NON_HOST_PRESET.test(name);
}

interface MapLike<T> {
  toArray(): T[];
  [key: string]: unknown;
}

/**
 * A view of one of the SDK's participant maps (`active`, `pinned`, `joined`, `waitlisted`) that holds only the host: reads
 * (`toArray`, `values`, `size`, `get`, `has`, iteration) are filtered, everything else (listeners) is the SDK's own.
 */
function hostOnlyMap<T extends { presetName?: string | undefined }>(map: MapLike<T>, selfPreset: () => string | undefined): MapLike<T> {
  const keep = (participant: T) => isHostParticipant(participant, selfPreset());
  const kept = () => map.toArray().filter(keep);
  return new Proxy(map, {
    get(target, prop) {
      switch (prop) {
        case "toArray":
          return kept;
        case "values":
          return () => kept().values();
        case "size":
          return kept().length;
        case "get":
          return (id: string) => {
            const found = (target.get as (key: string) => T | undefined)(id);
            return found && keep(found) ? found : undefined;
          };
        case "has":
          return (id: string) => {
            const found = (target.get as (key: string) => T | undefined)(id);
            return !!found && keep(found);
          };
        case "forEach":
          return (callback: (value: T) => void) => kept().forEach(callback);
        case Symbol.iterator:
          return () => kept().values();
        default: {
          const value = Reflect.get(target, prop, target);
          return typeof value === "function" ? value.bind(target) : value;
        }
      }
    },
  });
}

export interface MeetingLike {
  self: { presetName?: string | undefined };
  participants: Record<string, unknown>;
}

const PARTICIPANT_MAPS = ["active", "pinned", "joined", "waitlisted"] as const;

/**
 * The meeting a learner or an observer of a group room gives to the kit: the same meeting, but its participant lists hold only
 * the host, so the grid draws the host's tile and nobody else's, and nothing in the kit can show another participant. Anything
 * that is not a participant list is the SDK's own. A meeting without the lists is returned as it is.
 */
export function hostOnlyMeeting<M extends MeetingLike>(meeting: M): M {
  const participants = meeting.participants;
  if (!participants) return meeting;
  const selfPreset = () => meeting.self?.presetName;
  const view = new Proxy(participants, {
    get(target, prop) {
      const value = Reflect.get(target, prop, target);
      if (typeof prop === "string" && (PARTICIPANT_MAPS as readonly string[]).includes(prop) && value && typeof (value as MapLike<never>).toArray === "function") {
        return hostOnlyMap(value as MapLike<{ presetName?: string | undefined }>, selfPreset);
      }
      return typeof value === "function" ? value.bind(target) : value;
    },
  });
  return new Proxy(meeting, {
    get(target, prop) {
      if (prop === "participants") return view;
      const value = Reflect.get(target, prop, target);
      return typeof value === "function" ? value.bind(target) : value;
    },
  });
}

/** Every element name that is still in a config (for tests and for a last check before the kit is given the config). */
export function elementsOf(config: UiConfigLike): string[] {
  const found = new Set<string>();
  const visit = (element: unknown) => {
    if (typeof element === "string") found.add(tagOf(element));
    else if (Array.isArray(element)) {
      found.add(tagOf(element as Element));
      for (const child of element.slice(2)) visit(child);
    }
  };
  for (const value of Object.values(config.root ?? {})) {
    if (Array.isArray(value)) value.forEach(visit);
    else {
      for (const list of [value.children, value.add, value.prepend, ...Object.values(value.addBefore ?? {})]) (list ?? []).forEach(visit);
    }
  }
  return [...found];
}

// --- Google fonts -----------------------------------------------------------------------------------------------------------

const GOOGLE_FONT_HOSTS = ["fonts.googleapis.com", "fonts.gstatic.com"];

/** Whether an address is one of Google's font hosts (the kit's `provideGoogleFont` adds a preconnect and a stylesheet). */
export function isGoogleFontHref(href: string | null | undefined): boolean {
  if (!href) return false;
  try {
    return GOOGLE_FONT_HOSTS.includes(new URL(href, "https://page.invalid").hostname);
  } catch {
    return false;
  }
}

export interface LinkLike {
  getAttribute(name: string): string | null;
  remove(): void;
}
export interface LinkRoot {
  querySelectorAll(selector: string): ArrayLike<LinkLike>;
}

/** Removes every `<link>` the kit adds for a Google font (marked `data-rtk-font`, or pointing at Google's font hosts). Returns how many. */
export function removeGoogleFontLinks(root: LinkRoot): number {
  let removed = 0;
  for (const link of Array.from(root.querySelectorAll("link"))) {
    if (link.getAttribute("data-rtk-font") !== null || isGoogleFontHref(link.getAttribute("href"))) {
      link.remove();
      removed += 1;
    }
  }
  return removed;
}

// --- what the kit leaves in the browser ----------------------------------------------------------------------------------------

/** Key prefixes of the kit and its SDK in `localStorage` (chat drafts, display name, preferences, device choices). */
export const KIT_STORAGE_PREFIXES: readonly string[] = ["rtk-", "Realtimekit::", "[Realtimekit]"];

export interface StorageLike {
  readonly length: number;
  key(index: number): string | null;
  removeItem(key: string): void;
}

/** Removes the kit's keys, and only those. Never throws (storage may be blocked). Returns how many were removed. */
export function clearKitStorage(storage: StorageLike | null | undefined): number {
  if (!storage) return 0;
  try {
    const keys: string[] = [];
    for (let i = 0; i < storage.length; i++) {
      const key = storage.key(i);
      if (key && KIT_STORAGE_PREFIXES.some((prefix) => key.startsWith(prefix))) keys.push(key);
    }
    keys.forEach((key) => storage.removeItem(key));
    return keys.length;
  } catch {
    return 0;
  }
}

// --- leaving ------------------------------------------------------------------------------------------------------------------------

export interface LeavableMeeting {
  leave(): Promise<void> | void;
}

export interface LeaveEnvironment {
  storage: StorageLike | null;
  /** Subscribes to the page being hidden or closed; returns the unsubscribe. */
  onPageHide: (listener: () => void) => () => void;
}

/**
 * Ties the seat to its exits: `leave` (the Leave button, the kit's own leave button, a failure) and `dispose` (the component
 * goes away) and the page being hidden or closed all end the meeting **once** and clear what the kit stored. Nothing the SDK
 * says on failure is read or logged.
 */
export function bindLeave(meeting: LeavableMeeting, env: LeaveEnvironment): { leave: () => void; dispose: () => void } {
  let left = false;
  const leave = () => {
    if (left) return;
    left = true;
    clearKitStorage(env.storage);
    let pending: Promise<void> | void = undefined;
    try {
      pending = meeting.leave();
    } catch {
      // The seat is gone with the page whatever the SDK says.
    }
    // The SDK may write its preferences while leaving: clear them again once it is done.
    void Promise.resolve(pending)
      .catch(() => undefined)
      .finally(() => clearKitStorage(env.storage));
  };
  const unsubscribe = env.onPageHide(leave);
  return {
    leave,
    dispose: () => {
      unsubscribe();
      leave();
    },
  };
}
